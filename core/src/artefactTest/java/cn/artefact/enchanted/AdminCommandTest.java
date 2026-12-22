package cn.artefact.enchanted;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AdminCommandTest {
    private CommandSourceStack subject(Set<String> permissions) {
        var loader = getClass().getClassLoader();
        var sender = Proxy.newProxyInstance(loader, new Class<?>[]{CommandSender.class}, (obj,m,args) -> {
            if (m.getName().equals("hasPermission")) return permissions.contains(args[0]);
            throw new AssertionError(m);
        });
        return (CommandSourceStack) Proxy.newProxyInstance(loader, new Class<?>[]{CommandSourceStack.class},
                (obj,m,args) -> {
                    if (m.getName().equals("getSender")) return sender;
                    throw new AssertionError(m);
                });
    }

    @Test void limitsEachPermissionToItsOwnAction() throws Exception {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        List<AdminCommand.Action> calls = new ArrayList<>();
        dispatcher.getRoot().addChild(AdminCommand.tree((sender, action) -> calls.add(action),
                (sender, task) -> { throw new AssertionError("test command unexpectedly permitted"); }));
        for (var action : AdminCommand.Action.values()) {
            var user = subject(Set.of(action.permission()));
            for (var target : AdminCommand.Action.values()) {
                String line = "artefactenchanted " + target.id();
                assertThrows(CommandSyntaxException.class, () -> dispatcher.execute(line, subject(Set.of())));
                if (target == action) assertEquals(1, dispatcher.execute(line, user));
                else assertThrows(CommandSyntaxException.class, () -> dispatcher.execute(line, user));
            }
            for (String forbidden : List.of("give", "openmenu", "brokengear", "debug", "test give sword", "test expand"))
                assertThrows(CommandSyntaxException.class, () -> dispatcher.execute("artefactenchanted " + forbidden, user));
        }
        assertEquals(List.of(AdminCommand.Action.values()), calls);
    }
    @Test void onlyDedicatedPermissionCanDispatchBoundedSampleCommands() throws Exception {
        var dispatcher = new CommandDispatcher<CommandSourceStack>();
        dispatcher.getRoot().addChild(AdminCommand.tree((s,a) -> { throw new AssertionError(a); }, (s,task) -> 1));
        var tester = subject(Set.of(TestCommand.PERMISSION));
        String root = "artefactenchanted test ";
        for (Sample sample : Sample.values())
            assertEquals(1, dispatcher.execute(root + "give " + sample.id(),tester));
        for (String line : List.of("kit","forge s03","forge s04","forge books","put sharpness 2","remove protection","expand","check","desk",
                "give blank_melee","give blank_helmet","give blank_pickaxe","give rune","give success","give failure","give stack","give upgrade","give expand","give reverse","give rebirth","give dust","give book15","give book30","give book50","give book65")) {
            assertEquals(1, dispatcher.execute(root+line,tester));
            assertThrows(CommandSyntaxException.class, () -> dispatcher.execute(root+line,subject(Set.of())));
        }
        for (String bad : List.of("forge arbitrary","forge s03 extra","give diamond", "give sword 64", "give sword Player", "put unknown 2",
                "put sharpness 0", "put sharpness 256", "remove", "expand 9"))
            assertThrows(CommandSyntaxException.class, () -> dispatcher.execute(root+bad,tester));
        assertThrows(CommandSyntaxException.class, () -> dispatcher.execute("artefactenchanted reload",tester));
    }
}
