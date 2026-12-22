package cn.artefact.enchanted;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.mojang.brigadier.LiteralMessage;
import java.util.TreeSet;
import java.util.function.Function;
import org.bukkit.command.CommandSender;
import org.bukkit.inventory.PlayerInventory;

final class TestCommand {
    static final String PERMISSION = "artefactenchanted.admin.test";

    interface Handler {
        int run(CommandSender sender, Function<PlayerInventory,String> task);
    }

    static LiteralArgumentBuilder<CommandSourceStack> tree(Handler handler) {
        var root = Commands.literal("test").requires(ctx -> ctx.getSender().hasPermission(PERMISSION));
        root.then(Commands.literal("kit").executes(ctx -> handler.run(ctx.getSource().getSender(),TestCommand::kit)));
        var forge=Commands.literal("forge");
        for (String id:java.util.List.of("s03","s04","books")) {
            forge.then(Commands.literal(id).executes(ctx->handler.run(ctx.getSource().getSender(),inv->
                    ForgeSamples.give(inv,id,ArtefactEnchanted.getPlugin(ArtefactEnchanted.class).getDataFolder().toPath()))));
        }
        root.then(forge);
        var give = Commands.literal("give");
        for (Sample sample : Sample.values())
            give.then(Commands.literal(sample.id()).executes(ctx ->
                    handler.run(ctx.getSource().getSender(), inv -> SampleItems.give(inv, sample))));
        for (var category : MagicBook.Category.values()) {
            give.then(Commands.literal("blank_"+category.id()).executes(ctx ->
                    handler.run(ctx.getSource().getSender(),BookCodec.blank(category)::give)));
        }
        give.then(Commands.literal("rune").executes(ctx -> handler.run(ctx.getSource().getSender(),BookCodec.RUNE::give)));
        for (var type:java.util.List.of(BookCodec.Type.DUST,BookCodec.Type.UPGRADE,BookCodec.Type.EXPAND,
                BookCodec.Type.REVERSE,BookCodec.Type.REBIRTH)) {
            give.then(Commands.literal(type.name().toLowerCase(java.util.Locale.ROOT)).executes(ctx ->
                    handler.run(ctx.getSource().getSender(),inv->BookCodec.token(type).give(inv,type==BookCodec.Type.DUST?5:1))));
        }
        for (String name:java.util.List.of("stack","book15","book30","book50","book65")) {
            int bp=switch(name) { case "book15"->1500; case "book30"->3000; case "book50"->5000; case "book65"->6500; default->3200; };
            int used=bp==1500?4:bp==3000?2:0;
            var fixture=BookCodec.written(new MagicBook(MagicBook.Category.MELEE,"sharpness",1,bp,used));
            give.then(Commands.literal(name).executes(ctx -> handler.run(ctx.getSource().getSender(),
                    inv -> fixture.give(inv,name.equals("stack")?3:1))));
        }
        for (int bp : new int[]{0,10000}) {
            var fixture=BookCodec.written(new MagicBook(MagicBook.Category.MELEE,"sharpness",2,bp,0));
            give.then(Commands.literal(bp==0?"success":"failure")
                    .executes(ctx -> handler.run(ctx.getSource().getSender(),fixture::give)));
        }
        root.then(Commands.literal("desk").executes(ctx -> handler.run(ctx.getSource().getSender(),inv ->
                ArtefactEnchanted.getPlugin(ArtefactEnchanted.class).desk((org.bukkit.entity.Player)inv.getHolder()))));
        var put = Commands.literal("put");
        var remove = Commands.literal("remove");
        put.then(spellArgument().then(Commands.argument("level", IntegerArgumentType.integer(1,255))
                .executes(ctx -> change(handler,ctx,SlotPolicy.Operation.PUT,IntegerArgumentType.getInteger(ctx,"level")))));
        remove.then(spellArgument().executes(ctx -> change(handler,ctx,SlotPolicy.Operation.REMOVE,0)));
        return root.then(give).then(put).then(remove)
                .then(Commands.literal("check").executes(ctx ->
                        handler.run(ctx.getSource().getSender(), SampleItems::check)))
                .then(Commands.literal("expand").executes(ctx -> handler.run(ctx.getSource().getSender(), inv ->
                        SampleItems.change(inv, new SlotPolicy.Change(SlotPolicy.Operation.EXPAND,"",0)))));
    }

    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<CommandSourceStack,String> spellArgument() {
        return Commands.argument("spell",StringArgumentType.word()).suggests((ctx,builder)->{
            var gear=ConfigSet.gear();
            var keys=new TreeSet<>(gear.spells.keySet());
            keys.addAll(gear.locked);
            keys.stream().filter(k->k.startsWith(builder.getRemaining())).forEach(builder::suggest);
            return builder.buildFuture();
        });
    }
    private static int change(Handler handler,CommandContext<CommandSourceStack> ctx,
                              SlotPolicy.Operation op,int level) throws CommandSyntaxException {
        String key=StringArgumentType.getString(ctx,"spell");
        var gear=ConfigSet.gear();
        if (!gear.spells.containsKey(key) && !gear.locked.contains(key))
            throw new SimpleCommandExceptionType(new LiteralMessage("未知魔咒 "+key)).create();
        return handler.run(ctx.getSource().getSender(),inv->SampleItems.change(inv,new SlotPolicy.Change(op,key,level)));
    }

    private static String kit(PlayerInventory inv) {
        var melee=MagicBook.Category.MELEE;
        var items=java.util.List.of(SampleItems.create(Sample.SWORD),SampleItems.create(Sample.CHESTPLATE),
                BookCodec.written(new MagicBook(melee,"sharpness",1,3200,0)).create().asQuantity(4),
                BookCodec.written(new MagicBook(melee,"sharpness",2,0,0)).create(),
                BookCodec.RUNE.create(),BookCodec.DUST.create().asQuantity(8),
                BookCodec.token(BookCodec.Type.UPGRADE).create(),BookCodec.token(BookCodec.Type.EXPAND).create());
        var free=new java.util.ArrayList<Integer>();
        for (int i=0;i<36;i++) if (InputSlots.empty(inv.getItem(i))) free.add(i);
        if (free.size()<items.size()) throw new IllegalArgumentException("请为整套测试材料留出 8 格");
        for (var item:items) if (item.getAmount()>item.getMaxStackSize())
            throw new IllegalArgumentException("当前堆叠上限不足，请使用 test give 单独领取");
        for (int i=0;i<items.size();i++) inv.setItem(free.get(i),items.get(i));
        return "已领取工位材料。使用 /artefactenchanted test desk 打开书桌";
    }

    private TestCommand() {}
}
