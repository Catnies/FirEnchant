package cn.artefact.enchanted;

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.io.IOException;
import java.util.List;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class ArtefactEnchanted extends JavaPlugin {
    private ConfigSet config;
    private Settings boot;
    private SchemaStore storage;
    private Stations stations;
    WorkshopRules rules() { return config.workshop(); }
    BookPolicy books() { return config.books(); }
    private Settings current() { return config==null?boot:config.settings(); }
    boolean managed() { return current()!=null && current().testMode(); }
    boolean usable() { return isEnabled() && managed() && storage.ready() && config!=null; }
    String desk(Player player) {
        stations.testDesk(player);
        return "已请求测试书桌。";
    }
    private ConfigSet readConfig() throws IOException {
        var next=ConfigSet.read(getDataFolder().toPath());
        next.validateRegistry();
        return next;
    }
    private void install(ConfigSet next) {
        config=next;
        ConfigSet.publish(next);
    }

    @Override public void onEnable() {
        for (String name:ConfigSet.FILES)
            if (!new java.io.File(getDataFolder(),name).exists()) saveResource(name,false);
        try {
            boot=Settings.load(getDataFolder().toPath().resolve("config.yml"));
            install(readConfig());
        } catch (IOException | RuntimeException ex) {
            getLogger().log(Level.SEVERE,"M4.5 配置检查失败，工位停用，修正后可重新加载",ex);
        }
        storage = new SchemaStore(getDataFolder().toPath());
        storage.reportFailure(getLogger());
        stations = new Stations(this,new TradeStore(storage));
        getServer().getPluginManager().registerEvents(stations,this);
        DeskBridge.bind(this,stations);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event ->
                event.registrar().register(AdminCommand.tree(this::executeAdmin, this::executeTest), "魔咒槽位与测试装备"));
        getServer().getPluginManager().registerEvents(new SampleGuard(), this);
        getLogger().info("ArtefactEnchanted M4.5 · " + mode(current()) +
                (managed() ? "。隔离服接管附魔台，工位按试点白名单开放。" : "。未接管附魔台。"));
        if (managed() && java.nio.file.Files.isDirectory(getDataFolder().toPath().resolve("forge-samples"))) {
            getServer().getScheduler().runTask(this,()->{
                if (config==null || !managed() || !config.equipment().starlightEnabled) return;
                for (String name:List.of("s03","s04")) {
                    try {
                        ForgeSamples.verify(getDataFolder().toPath(),name);
                        getLogger().info("Forge "+name+" 副本自检通过，未操作背包或经济");
                    } catch (RuntimeException | LinkageError ex) {
                        getLogger().log(Level.WARNING,"Forge "+name+" 副本自检未通过，请核查本服身份接口和试点配置",ex);
                    }
                }
            });
        }
        for (String old : List.of("FirEnchantKt", "EnchantmentSlots")) {
            if (getServer().getPluginManager().getPlugin(old) != null)
                getLogger().warning("检测到 " + old + "，该插件仍可能独立修改物品。请分开测试。");
        }
    }

    private String mode(Settings active) {
        if (config==null) return "配置未就绪，禁止写入";
        return active != null && active.testMode() ? "隔离测试模式" : "只读";
    }

    private int executeTest(CommandSender sender, java.util.function.Function<org.bukkit.inventory.PlayerInventory,String> task) {
        if (!isEnabled() || !sender.hasPermission(TestCommand.PERMISSION)) return 0;
        if (!(sender instanceof Player player)) {
            tell(sender, "请由获授权的玩家本人执行测试命令。");
            return 0;
        }
        if (current() == null || !current().testMode()) {
            tell(sender, "测试未开启。仅限隔离环境，在 config.yml 设 read-only: false 和 test-mode: true 后重载配置。");
            return 0;
        }
        if (!usable() || stations.busy(player.getUniqueId())) {
            tell(sender,"工位未就绪或交易正在结算，请检查 status。");
            return 0;
        }
        try {
            tell(sender, task.apply(player.getInventory()));
            return 1;
        } catch (IllegalArgumentException ex) {
            tell(sender, "已拒绝 · " + ex.getMessage());
        } catch (RuntimeException ex) {
            getLogger().log(Level.SEVERE, "AE 测试操作失败", ex);
            tell(sender, "操作异常，请核对背包和日志。");
        }
        return 0;
    }

    private boolean executeAdmin(CommandSender sender, AdminCommand.Action action) {
        if (!isEnabled()) return false;
        Settings active = current();
        return switch (action) {
            case STATUS -> {
                tell(sender, getPluginMeta().getVersion() + " / MC " + getServer().getMinecraftVersion()
                        + " / " + mode(active) + " / " + storage.status());
                tell(sender, config == null ? "无有效配置" : "8 份配置，物品 ID "+config.equipment().items.size()+"，明细上限 " + active.inspectMaxLines());
                if (config!=null) tell(sender,"Forge 成品 schema 1 · 登记 "+config.equipment().forge.size()+
                        " 件 · 璀璨星辰写入 "+(usable() && config.equipment().starlightEnabled));
                tell(sender, "M4.5 工位 " + (usable() ? "就绪" : "未开放") + " · " + stations.deskStatus);
                tell(sender, Money.active()==null ? "祛魔暂停 · 未找到 XConomy 的 Vault 服务" : "祛魔经济 · XConomy 实扣");
                var plugins = getServer().getPluginManager();
                for (String name : List.of("PlaceholderAPI", "CraftEngine", "NeigeItems", "Vault",
                        "XConomy", "ArtefactForge", "FirEnchantKt", "EnchantmentSlots")) {
                    var plugin = plugins.getPlugin(name);
                    tell(sender, name + " " + (plugin == null ? "未安装" :
                            plugin.getPluginMeta().getVersion() + (plugin.isEnabled() ? " 已启用" : " 未启用")));
                }
                yield true;
            }
            case VALIDATE, RELOAD -> {
                try {
                    var next=readConfig();
                    if (action == AdminCommand.Action.RELOAD) {
                        if (stations.settling()) throw new IllegalArgumentException("请等待交易完成");
                        stations.clear();
                        install(next);
                    }
                    tell(sender, action == AdminCommand.Action.RELOAD ? "配置已更新 · " + mode(current()) : "配置有效，未应用");
                    yield true;
                } catch (IOException | RuntimeException ex) {
                    tell(sender, "未切换配置。" + ex.getMessage());
                    yield false;
                }
            }
            case INSPECT -> inspect(sender, active);
        };
    }

    private boolean inspect(CommandSender sender, Settings active) {
        if (!(sender instanceof Player player)) {
            tell(sender, "请由玩家手持物品检查。");
            return false;
        }
        if (config == null) {
            tell(sender, "请先修正并重载配置。");
            return false;
        }
        var stack = player.getInventory().getItemInMainHand();
        if (stack.isEmpty()) {
            tell(sender, "主手为空。");
            return false;
        }
        var external=ExternalIds.read(stack);
        if (ForgeSlots.applies(config.equipment(),external,stack.getPersistentDataContainer())) {
            try {
                String id=ForgeSlots.identity(config.equipment(),external,stack.getType().name(),stack.getAmount());
                var slots=ForgeSlots.read(id,stack.getPersistentDataContainer(),stack.getEnchantments().size());
                var entry=config.equipment().forge.get(id);
                tell(sender,entry.name()+" · "+slots.describe());
                tell(sender,"配方 "+entry.recipe()+" · 目标 "+entry.target()+" · "+
                        (ForgeSlots.writable(config.equipment(),id)?describe(id):"已登记，仅查看"));
                stack.getEnchantments().entrySet().stream().map(e->e.getKey().key().asString()+" "+e.getValue())
                        .sorted().limit(active.inspectMaxLines()).forEach(line->tell(sender,line));
                return true;
            } catch (IllegalArgumentException ex) {
                tell(sender,"拒绝写入 · "+ex.getMessage());
                getLogger().warning("Forge 档案检查 "+external.ids()+" · "+ex.getMessage());
                return false;
            }
        }
        if (config.equipment().daggerEnabled && Gear.pilot(external,stack.getType().name(),stack.getAmount())) {
            try {
                var gear=Gear.read(stack);
                tell(sender,describe(gear.id())+" · NI 主身份 · "+gear.slots().describe());
                if (external.ids().contains(Gear.MODEL)) tell(sender,Gear.MODEL+" · 仅外观");
                return true;
            } catch (IllegalArgumentException ex) { tell(sender,ex.getMessage()); return false; }
        }
        for (String id:external.ids()) tell(sender,describe(id)+" · 外部物品只读");
        for (String source:external.failed()) tell(sender,source+" 身份读取失败，禁止写入");
        if (!external.ids().isEmpty() || !external.failed().isEmpty()) return true;
        if (BookCodec.marked(stack.getPersistentDataContainer())) {
            try {
                var item=BookCodec.read(stack);
                tell(sender,item.title()+(item.book()==null?"":" · "+item.book().encode()));
                return true;
            } catch (IllegalArgumentException e) {
                tell(sender,e.getMessage());
                return false;
            }
        }
        var enchantments = stack.getEnchantments();
        var report = SlotReport.read(stack.getPersistentDataContainer(), enchantments.size());
        tell(sender, stack.getType().name() + " · " + report.describe());
        if (SlotData.tagged(stack.getPersistentDataContainer())) {
            try {
                var identity=SampleItems.read(stack);
                tell(sender, "测试实例 " + identity.id());
                tell(sender,describe(EquipmentRules.id(identity.sample())));
            } catch (IllegalArgumentException invalid) {
                tell(sender, "样品无效 · " + invalid.getMessage());
            }
        }
        else tell(sender,"未识别物品，禁止写入");
        enchantments.entrySet().stream()
                .map(entry -> entry.getKey().key().asString() + " " + entry.getValue())
                .sorted().limit(active.inspectMaxLines()).forEach(line -> tell(sender, line));
        return true;
    }

    private String describe(String id) {
        var p=config.equipment().items.get(id);
        if (p==null) return id+" · 未登记，禁止写入";
        return id+" · "+p.group()+" · 允许附魔 "+p.enabled()+" · 允许拓展 "+(p.enabled() && p.expandable())
                +" · 配置上限 "+new java.util.TreeMap<>(p.limits())+" · 适配例外 "+p.incompatible()
                +" · 互斥例外 "+p.allow()+" · 额外互斥 "+p.conflicts();
    }

    private static void tell(CommandSender sender, String message) {
        sender.sendMessage(Component.text(ConfigSet.text("prefix") + message));
    }

    @Override public void onDisable() {
        if (stations != null) stations.clear();
        if (storage != null) storage.close();
        boot=null;
        install(null);
    }
}
