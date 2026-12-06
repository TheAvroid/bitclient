/*
 * BitClient live ASSETS (the jar is locked while the game runs, so new textures/models/blockstates cannot go in it).
 *
 * tools/vox_assets.py <what> live copies what it wrote into the instance's folder pack resourcepacks/bitclient-live.
 * This attaches to the running game's JDWP port (localhost only, the same one HotSwap.java uses), waits for the render
 * thread to enter Minecraft.tick(), and there calls, in the game:
 *     repo = Minecraft.getInstance().getResourcePackRepository(); repo.reload();   // finds the folder pack
 *     repo.addPack("file/bitclient-live");                                          // top of the list (wins)
 *     Minecraft.getInstance().options.updateResourcePacks(repo);                    // saves options + F3+T reload
 * Already on: the pack is reloaded only (F3+T). Nothing in the game's code changes.
 *
 * Usage: java LivePack.java <port> [packId]
 */

import com.sun.jdi.*;
import com.sun.jdi.connect.AttachingConnector;
import com.sun.jdi.connect.Connector;
import com.sun.jdi.event.*;
import com.sun.jdi.request.BreakpointRequest;
import com.sun.jdi.request.EventRequest;

import java.util.List;
import java.util.Map;

public class LivePack {
    public static void main(String[] args) throws Exception {
        String port = args.length > 0 ? args[0] : "5005";
        String packId = args.length > 1 ? args[1] : "file/bitclient-live";
        AttachingConnector con = Bootstrap.virtualMachineManager().attachingConnectors().stream()
            .filter(c -> c.name().equals("com.sun.jdi.SocketAttach")).findFirst().orElseThrow();
        Map<String, Connector.Argument> a = con.defaultArguments();
        a.get("hostname").setValue("127.0.0.1");
        a.get("port").setValue(port);
        VirtualMachine vm = con.attach(a);
        try {
            ClassType mcClass = (ClassType) vm.classesByName("net.minecraft.client.Minecraft").get(0);
            Method tick = mcClass.methodsByName("tick", "()V").get(0);
            BreakpointRequest bp = vm.eventRequestManager().createBreakpointRequest(tick.location());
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
            if (th == null) throw new IllegalStateException("the game never ticked in 10 s (paused in a menu? still loading?)");
            try {
                ObjectReference mc = (ObjectReference) mcClass.invokeMethod(th, mcClass.methodsByName("getInstance").get(0), List.of(), 0);
                ObjectReference repo = (ObjectReference) call(th, mc, "getResourcePackRepository", List.of());
                call(th, repo, "reload", List.of());
                BooleanValue avail = (BooleanValue) call(th, repo, "isAvailable", List.of(vm.mirrorOf(packId)));
                if (!avail.value()) throw new IllegalStateException(packId + " is not in the game's pack list (no pack.mcmeta?)");
                BooleanValue added = (BooleanValue) call(th, repo, "addPack", List.of(vm.mirrorOf(packId)));
                ObjectReference options = (ObjectReference) mc.getValue(mcClass.fieldByName("options"));
                call(th, options, "updateResourcePacks", List.of(repo));   // reloads only when the list changed...
                if (!added.value()) call(th, mc, "reloadResourcePacks", List.of());   // ...so already on: F3+T
                System.out.println((added.value() ? "turned on " : "already on, reloaded ") + packId + " -- the game is reloading its resources");
            } finally {
                th.resume();
            }
        } finally {
            vm.dispose();
        }
    }

    static Value call(ThreadReference th, ObjectReference o, String name, List<? extends Value> args) throws Exception {
        Method m = o.referenceType().methodsByName(name).stream().filter(x -> x.argumentTypeNames().size() == args.size()).findFirst()
            .orElseThrow(() -> new NoSuchMethodException(name));
        return o.invokeMethod(th, m, args, 0);
    }
}
