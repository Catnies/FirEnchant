package cn.artefact.enchanted;

import java.util.*;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import org.bukkit.Bukkit;
import org.bukkit.inventory.ItemStack;

/** Optional APIs are loaded from their owners. No display-name, lore or material fallback. */
record ExternalIds(List<String> ids,List<String> failed) {
    private record Source(String plugin,String prefix,String type,String method) {}
    private static final List<Source> SOURCES=List.of(
            new Source("NeigeItems","ni:","pers.neige.neigeitems.utils.ItemUtils","getItemId"),
            new Source("CraftEngine","ce:","net.momirealms.craftengine.bukkit.api.CraftEngineItems","getCustomItemId"));

    // Query only the ID method. Enumerating all NI methods also resolves optional NBT classes.
    static MethodHandle lookup(ClassLoader loader,String type,String method) throws ReflectiveOperationException {
        Class<?> result=method.equals("getItemId")?String.class:
                Class.forName("net.momirealms.craftengine.core.util.Key",false,loader);
        var signature=MethodType.methodType(result,ItemStack.class);
        return MethodHandles.publicLookup().findStatic(Class.forName(type,false,loader),method,signature)
                .asType(signature.changeReturnType(Object.class));
    }
    private static Object identify(MethodHandle handle,ItemStack stack) throws ReflectiveOperationException {
        try { return (Object)handle.invokeExact(stack); }
        catch (Error error) { throw error; }
        catch (Throwable error) { throw new ReflectiveOperationException(error); }
    }
    static ExternalIds read(ItemStack stack) {
        List<String> ids=new ArrayList<>(), failures=new ArrayList<>();
        for (var source:SOURCES) {
            var plugin=Bukkit.getPluginManager().getPlugin(source.plugin);
            if (plugin==null || !plugin.isEnabled()) continue;
            try {
                var api=lookup(plugin.getClass().getClassLoader(),source.type,source.method);
                var value=identify(api,stack.clone());
                if (value!=null && !value.toString().isBlank()) ids.add(source.prefix+value);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError error) {
                failures.add(source.plugin);
            }
        }
        return new ExternalIds(List.copyOf(ids),List.copyOf(failures));
    }
    static void requireLocal(ItemStack stack) {
        var external=read(stack);
        if (!external.ids.isEmpty() || !external.failed.isEmpty())
            throw new IllegalArgumentException(ConfigSet.text("external"));
    }
}
