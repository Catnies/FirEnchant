package cn.artefact.enchanted;

import io.papermc.paper.persistence.PersistentDataContainerView;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import org.bukkit.NamespacedKey;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class SlotReportTest {
    private final Map<String,Object> fields = new HashMap<>(Map.of(
            "fixed_schema",1, "fixed_rule","W1", "fixed_source","drop", "fixed_base",2, "fixed_cap",3));
    private final PersistentDataContainerView data = (PersistentDataContainerView) Proxy.newProxyInstance(
            getClass().getClassLoader(), new Class<?>[]{PersistentDataContainerView.class}, (proxy, method, args) -> {
                if (method.getName().equals("getKeys")) return java.util.Set.of();
                if (!method.getName().equals("has") && !method.getName().equals("get"))
                    throw new AssertionError("Unexpected access " + method);
                var key = (NamespacedKey)args[0];
                assertEquals("artefactenchanted", key.getNamespace());
                Object value = fields.get(key.getKey());
                if (method.getName().equals("get")) return value;
                return args.length == 1 ? value != null :
                        ((PersistentDataType<?,?>)args[1]).getPrimitiveType().isInstance(value);
            });
    @Test void readsWithoutWriting() {
        var before = Map.copyOf(fields);
        assertEquals("来源 drop，规则 W1，B=2 H=3 E=0 U/C=1/2，空槽 1，可拓展 1", SlotReport.read(data,1).describe());
        assertEquals(before, fields);
        fields.put("extra_slots", 1);
        assertEquals("超额 1，保留原咒", SlotReport.read(data,4).reason());
    }
    @Test void missingUnknownAndPartialStayUnmanaged() {
        fields.put("fixed_schema",2);
        assertEquals(-1, SlotReport.read(data,2).base());
        fields.remove("fixed_schema");
        assertEquals(-1, SlotReport.read(data,2).base());
        fields.clear();
        assertEquals(-1, SlotReport.read(data,2).base());
        fields.put("extra_slots",1);
        assertEquals(-1, SlotReport.read(data,2).base());
    }
    @Test void malformedAndOverflow() {
        for (var extra : new Object[]{"1", -1, 2, Integer.MAX_VALUE}) {
            fields.put("extra_slots", extra);
            assertEquals(-1, SlotReport.read(data,0).base());
        }
        fields.put("extra_slots", 0);
        fields.put("fixed_rule","\nbad");
        assertEquals(-1, SlotReport.read(data,0).base());
    }
}
