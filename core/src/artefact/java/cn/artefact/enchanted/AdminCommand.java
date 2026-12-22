package cn.artefact.enchanted;

import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import java.util.Locale;
import org.bukkit.command.CommandSender;

final class AdminCommand {
    enum Action {
        STATUS, VALIDATE, INSPECT, RELOAD;
        String id() { return name().toLowerCase(Locale.ROOT); }
        String permission() { return "artefactenchanted.admin." + id(); }
    }

    interface Handler {
        boolean handle(CommandSender sender, Action action);
    }

    static LiteralCommandNode<CommandSourceStack> tree(Handler handler, TestCommand.Handler tests) {
        var root = Commands.literal("artefactenchanted").requires(source -> {
            for (var action : Action.values())
                if (source.getSender().hasPermission(action.permission())) return true;
            return source.getSender().hasPermission(TestCommand.PERMISSION);
        });
        for (var action : Action.values()) {
            root.then(Commands.literal(action.id())
                    .requires(source -> source.getSender().hasPermission(action.permission()))
                    .executes(ctx -> {
                        var sender = ctx.getSource().getSender();
                        if (!sender.hasPermission(action.permission())) return 0;
                        return handler.handle(sender, action) ? 1 : 0;
                    }));
        }
        return root.then(TestCommand.tree(tests)).build();
    }

    private AdminCommand() {}
}
