/*
 * BitClient live code reload.
 *
 * Compares build/classes/java/main against the snapshot of what the running game was
 * last given, attaches to the game's JDWP port (localhost only) and redefines every
 * changed class that is already loaded. Standard HotSpot redefinition: method bodies
 * may change; adding/removing fields or methods needs a restart, as do mixins (they
 * are woven into Minecraft classes, not loaded as themselves). NEW classes are defined
 * in the game first (defineNew) -- so keep new code in new top-level classes: a new
 * lambda or nested class inside an EXISTING class adds a method / nest member to it.
 *
 * Usage: java HotSwap.java <classesDir> <stateFile> <port> [--baseline | --skip-mixins | --only=Name,...]
 */

import com.sun.jdi.*;
import com.sun.jdi.event.BreakpointEvent;
import com.sun.jdi.event.Event;
import com.sun.jdi.event.EventSet;
import com.sun.jdi.request.BreakpointRequest;
import com.sun.jdi.request.EventRequest;
import com.sun.jdi.connect.AttachingConnector;
import com.sun.jdi.connect.Connector;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.*;
import java.util.stream.Stream;

public class HotSwap {
    public static void main(String[] args) throws Exception {
        Path classes = Path.of(args[0]);
        Path state = Path.of(args[1]);
        int port = Integer.parseInt(args[2]);
        boolean baseline = args.length > 3 && args[3].equals("--baseline");
        // --skip-mixins: swap the plain classes even though mixins changed too (the mixins stay as the game loaded them
        // until a restart). Only safe when the swapped classes do not need the mixin change -- the caller's call.
        boolean skipMixins = java.util.Arrays.asList(args).contains("--skip-mixins");
        // --only=Name[,Name...]: swap just the changed classes whose name contains one of these (everything else -- new
        // classes, mixins, other edits -- is left for the next restart). The caller vouches they stand alone.
        String only = java.util.Arrays.stream(args).filter(a -> a.startsWith("--only=")).map(a -> a.substring(7)).findFirst().orElse(null);

        Map<String, String> now = hashAll(classes);
        Properties old = new Properties();
        if (Files.exists(state)) try (Reader r = Files.newBufferedReader(state)) { old.load(r); }

        if (baseline || old.isEmpty()) {
            save(state, now);
            System.out.println("Baseline saved (" + now.size() + " classes). Future runs swap anything that differs from this.");
            return;
        }

        List<String> changed = new ArrayList<>(), added = new ArrayList<>(), mixins = new ArrayList<>();
        for (var e : now.entrySet()) {
            String prev = old.getProperty(e.getKey());
            boolean mixinPkg = e.getKey().contains(".mixin.") || e.getKey().contains(".mixininterface.");
            if (prev == null) (mixinPkg ? mixins : added).add(e.getKey());   // (a NEW mixin is a restart too, never defined)
            else if (!prev.equals(e.getValue())) {
                if (e.getKey().contains(".mixin.") || e.getKey().contains(".mixininterface.")) mixins.add(e.getKey());
                else changed.add(e.getKey());
            }
        }

        if (only != null) {
            List<String> names = java.util.Arrays.asList(only.split(","));
            changed.removeIf(c -> names.stream().noneMatch(c::contains));
            added.forEach(c -> System.out.println("left for restart (new class): " + c));
            mixins.forEach(c -> System.out.println("left for restart (mixin): " + c));
            added.clear();
            mixins.clear();
        }

        if (changed.isEmpty() && added.isEmpty() && mixins.isEmpty()) {
            System.out.println("No code changes since the last swap.");
            return;
        }
        added.forEach(c -> System.out.println("new class: " + c));
        mixins.forEach(c -> System.out.println("MIXIN CHANGED (needs restart): " + c));

        if (changed.isEmpty() && added.isEmpty()) { System.out.println("Nothing that can be swapped live."); System.exit(2); }
        if (!mixins.isEmpty() && !skipMixins) {
            // Mixins are woven into Minecraft's classes at load: only a restart changes them.
            System.out.println("NOT SWAPPED: this change set includes mixins -> restart + install.bat.");
            changed.forEach(c -> System.out.println("  held back: " + c));
            System.exit(2);
        }

        VirtualMachine vm = attach(port);
        int exit = 0;
        try {
            // NEW CLASSES LIVE (BitClient 2026-12-05, user: "you cant make the rebuilt jar load in live?"): defined in the
            // running game by its own class loader (the one that loaded MeteorClient), before the changed classes that call
            // them are swapped in. A class that needs another new one first is retried until none is left or none moves.
            Set<String> defined = new HashSet<>();
            if (!added.isEmpty()) {
                List<String> left = new ArrayList<>();
                for (String n : added) if (vm.classesByName(n).isEmpty()) left.add(n); else defined.add(n);
                if (!left.isEmpty()) defineNew(vm, classes, left, defined);
                if (defined.size() < added.size()) {
                    added.stream().filter(n -> !defined.contains(n)).forEach(n -> System.out.println("COULD NOT DEFINE: " + n));
                    System.out.println("NOT SWAPPED: a new class did not load -> restart + install.bat.");
                    exit = 2;
                    return;
                }
            }
            Map<ReferenceType, byte[]> swap = new LinkedHashMap<>();
            List<String> notLoaded = new ArrayList<>();
            for (String name : changed) {
                List<ReferenceType> types = vm.classesByName(name);
                if (types.isEmpty()) { notLoaded.add(name); continue; }
                byte[] bytes = Files.readAllBytes(classes.resolve(name.replace('.', '/') + ".class"));
                for (ReferenceType t : types) swap.put(t, bytes);
            }

            if (!swap.isEmpty()) {
                try {
                    vm.redefineClasses(swap);
                } catch (UnsupportedOperationException | LinkageError | IllegalArgumentException ex) {
                    System.out.println("SWAP REFUSED by the JVM: " + ex);
                    System.out.println("Usually a field/method was added or removed, or a signature changed -> restart the game.");
                    exit = 1;
                    return;
                }
                swap.keySet().stream().map(ReferenceType::name).distinct().forEach(n -> System.out.println("swapped: " + n));
            }
            notLoaded.forEach(n -> System.out.println("not loaded yet (game will load the OLD copy from the jar until restart): " + n));

            // Record what the game now runs: swapped classes take their new hash; everything else keeps the old one.
            Map<String, String> next = new TreeMap<>();
            for (String k : old.stringPropertyNames()) next.put(k, old.getProperty(k));
            Set<String> swappedNames = new HashSet<>();
            swap.keySet().forEach(t -> swappedNames.add(t.name()));
            for (String n : swappedNames) next.put(n, now.get(n));
            for (String n : defined) next.put(n, now.get(n));
            save(state, next);
            System.out.println("Done: " + swappedNames.size() + " class(es) swapped, " + defined.size() + " new class(es) defined -- live.");
        } finally {
            vm.dispose(); // detach only; the game keeps running
            if (exit != 0) System.exit(exit);
        }
    }

    /** Defines each new class in the game: waits for the render thread in Minecraft.tick(), then calls the mod class
     *  loader's ClassLoader.defineClass(name, bytes, 0, n) there (JDI ignores the method being protected). */
    static void defineNew(VirtualMachine vm, Path classes, List<String> left, Set<String> defined) throws Exception {
        ClassType anchor = (ClassType) vm.classesByName("meteordevelopment.meteorclient.MeteorClient").get(0);
        ClassLoaderReference loader = anchor.classLoader();
        Method define = ((ClassType) loader.referenceType()).concreteMethodByName("defineClass", "(Ljava/lang/String;[BII)Ljava/lang/Class;");
        ArrayType byteArray = (ArrayType) vm.classesByName("byte[]").get(0);
        ClassType mcClass = (ClassType) vm.classesByName("net.minecraft.client.Minecraft").get(0);
        BreakpointRequest bp = vm.eventRequestManager().createBreakpointRequest(mcClass.methodsByName("tick", "()V").get(0).location());
        bp.setSuspendPolicy(EventRequest.SUSPEND_EVENT_THREAD);
        bp.enable();
        ThreadReference th = null;
        long until = System.currentTimeMillis() + 10000;
        while (th == null && System.currentTimeMillis() < until) {
            EventSet es = vm.eventQueue().remove(1000);
            if (es == null) continue;
            for (Event e : es) if (e instanceof BreakpointEvent be) th = be.thread();
            if (th == null) es.resume();
        }
        bp.disable();
        vm.eventRequestManager().deleteEventRequest(bp);
        if (th == null) { System.out.println("the game never ticked in 10 s (still loading? on the title screen?) -- new classes not defined"); return; }
        try {
            boolean moved = true;
            while (!left.isEmpty() && moved) {
                moved = false;
                for (Iterator<String> it = left.iterator(); it.hasNext(); ) {
                    String n = it.next();
                    byte[] b = Files.readAllBytes(classes.resolve(n.replace('.', '/') + ".class"));
                    ArrayReference arr = byteArray.newInstance(b.length);
                    arr.disableCollection();
                    try {
                        List<Value> vals = new ArrayList<>(b.length);
                        for (byte x : b) vals.add(vm.mirrorOf(x));
                        arr.setValues(vals);
                        StringReference name = vm.mirrorOf(n);
                        name.disableCollection();
                        loader.invokeMethod(th, define, List.of(name, arr, vm.mirrorOf(0), vm.mirrorOf(b.length)), 0);
                        name.enableCollection();
                        System.out.println("defined: " + n);
                        defined.add(n);
                        it.remove();
                        moved = true;
                    } catch (InvocationException ex) {
                        String why = ex.exception().referenceType().name();
                        if (!why.equals("java.lang.NoClassDefFoundError")) { System.out.println("define " + n + " failed: " + why); it.remove(); }
                    } finally {
                        arr.enableCollection();
                    }
                }
            }
        } finally {
            th.resume();
        }
    }

    static VirtualMachine attach(int port) throws Exception {
        AttachingConnector c = Bootstrap.virtualMachineManager().attachingConnectors().stream()
            .filter(x -> x.name().equals("com.sun.jdi.SocketAttach")).findFirst().orElseThrow();
        Map<String, Connector.Argument> a = c.defaultArguments();
        a.get("hostname").setValue("127.0.0.1");
        a.get("port").setValue(Integer.toString(port));
        a.get("timeout").setValue("5000");
        try {
            return c.attach(a);
        } catch (IOException e) {
            System.out.println("Could not reach the game on port " + port + ". Is BitClient running (launched with the debug port)?");
            System.exit(3);
            return null;
        }
    }

    static Map<String, String> hashAll(Path root) throws Exception {
        Map<String, String> out = new TreeMap<>();
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        try (Stream<Path> s = Files.walk(root)) {
            for (Path p : (Iterable<Path>) s.filter(f -> f.toString().endsWith(".class"))::iterator) {
                String rel = root.relativize(p).toString().replace('\\', '/');
                String name = rel.substring(0, rel.length() - ".class".length()).replace('/', '.');
                out.put(name, HexFormat.of().formatHex(md.digest(Files.readAllBytes(p))));
            }
        }
        return out;
    }

    static void save(Path state, Map<String, String> m) throws IOException {
        Properties p = new Properties();
        m.forEach(p::setProperty);
        Path dir = state.toAbsolutePath().getParent();
        if (dir != null) Files.createDirectories(dir);
        try (Writer w = Files.newBufferedWriter(state)) { p.store(w, "classes the running game has"); }
    }
}
