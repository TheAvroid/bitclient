/*
 * BitClient: call one static no-argument method in the RUNNING game (JDWP 5005, localhost only), on the render thread
 * inside Minecraft.tick() -- e.g. to start something a new class adds (HotSwap defines it; nothing runs it until a restart
 * re-runs the init that calls it).
 *
 * Usage: java LiveCall.java <port> <fully.qualified.Class> <staticMethod>
 */

import com.sun.jdi.*;
import com.sun.jdi.connect.AttachingConnector;
import com.sun.jdi.connect.Connector;
import com.sun.jdi.event.*;
import com.sun.jdi.request.BreakpointRequest;
import com.sun.jdi.request.EventRequest;

import java.util.List;
import java.util.Map;

public class LiveCall {
    public static void main(String[] args) throws Exception {
        AttachingConnector con = Bootstrap.virtualMachineManager().attachingConnectors().stream()
            .filter(c -> c.name().equals("com.sun.jdi.SocketAttach")).findFirst().orElseThrow();
        Map<String, Connector.Argument> a = con.defaultArguments();
        a.get("hostname").setValue("127.0.0.1");
        a.get("port").setValue(args[0]);
        VirtualMachine vm = con.attach(a);
        try {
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
            if (th == null) throw new IllegalStateException("the game never ticked in 10 s");
            try {
                // a class HotSwap defined is not initialised (nor visible to classesByName) until used: Class.forName it first,
                // through the mod's loader (the one that loaded MeteorClient)
                if (vm.classesByName(args[1]).isEmpty()) {
                    ClassType cls = (ClassType) vm.classesByName("java.lang.Class").get(0);
                    Method forName = cls.concreteMethodByName("forName", "(Ljava/lang/String;ZLjava/lang/ClassLoader;)Ljava/lang/Class;");
                    ClassLoaderReference loader = vm.classesByName("meteordevelopment.meteorclient.MeteorClient").get(0).classLoader();
                    cls.invokeMethod(th, forName, List.of(vm.mirrorOf(args[1]), vm.mirrorOf(true), loader), 0);
                }
                List<ReferenceType> types = vm.classesByName(args[1]);
                if (types.isEmpty()) throw new IllegalStateException(args[1] + " is not in the game (hotswap.bat defines new classes)");
                ClassType target = (ClassType) types.get(0);
                Method m = target.methodsByName(args[2]).stream().filter(x -> x.isStatic() && x.argumentTypeNames().isEmpty()).findFirst()
                    .orElseThrow(() -> new NoSuchMethodException(args[1] + "." + args[2] + "()"));
                Value r = target.invokeMethod(th, m, List.of(), 0);
                System.out.println("called " + args[1] + "." + args[2] + "()" + (r == null ? "" : " -> " + r));
            } finally {
                th.resume();
            }
        } finally {
            vm.dispose();
        }
    }
}
