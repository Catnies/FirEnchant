package cn.artefact.enchanted;

import java.lang.reflect.Method;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Only trust the active Vault 1 service registered by the local XConomy. */
final class Money {
    enum Reply { SUCCESS, REJECTED, UNKNOWN }
    private final Object account;
    private final Class<?> api;
    private final Method hasAccount, has, withdraw, deposit, success;
    private final Plugin provider;

    Money(ClassLoader loader,Object account,Plugin provider) throws ReflectiveOperationException {
        api=Class.forName("net.milkbowl.vault.economy.Economy",false,loader);
        this.account=account;
        this.provider=provider;
        hasAccount=api.getMethod("hasAccount",OfflinePlayer.class);
        has=api.getMethod("has",OfflinePlayer.class,double.class);
        withdraw=api.getMethod("withdrawPlayer",OfflinePlayer.class,double.class);
        deposit=api.getMethod("depositPlayer",OfflinePlayer.class,double.class);
        success=withdraw.getReturnType().getMethod("transactionSuccess");
    }
    static Money active() {
        try {
            var pm=Bukkit.getPluginManager();
            var vault=pm.getPlugin("Vault");
            var xc=pm.getPlugin("XConomy");
            if (vault==null || xc==null || !vault.isEnabled() || !xc.isEnabled()) return null;
            var loader=vault.getClass().getClassLoader();
            var api=Class.forName("net.milkbowl.vault.economy.Economy",false,loader);
            var service=Bukkit.getServicesManager().getRegistration(api);
            if (service==null || service.getPlugin()!=xc ||
                    !"XConomy".equalsIgnoreCase(String.valueOf(api.getMethod("getName").invoke(service.getProvider())))) return null;
            return new Money(loader,service.getProvider(),xc);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) { return null; }
    }
    private boolean current() {
        return provider.isEnabled() && Bukkit.getServicesManager().load(api)==account;
    }
    void check(Player player,int amount) {
        try {
            if (!current() || !(boolean)hasAccount.invoke(account,player) || !(boolean)has.invoke(account,player,(double)amount))
                throw new IllegalArgumentException("账户不可用或余额不足，需要 "+amount);
        } catch (ReflectiveOperationException ex) {
            throw new IllegalArgumentException("无法查询余额，祛魔已暂停",ex);
        }
    }
    Reply send(OfflinePlayer player,int amount,boolean refund) {
        try {
            if (!current() || amount<=0) return Reply.REJECTED;
            Object response=(refund?deposit:withdraw).invoke(account,player,(double)amount);
            if (response==null) return Reply.UNKNOWN;
            return (boolean)success.invoke(response)?Reply.SUCCESS:Reply.REJECTED;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError ex) { return Reply.UNKNOWN; }
    }
}
