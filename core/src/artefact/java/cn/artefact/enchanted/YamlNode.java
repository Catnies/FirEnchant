package cn.artefact.enchanted;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.*;

/** Strict YAML object with diagnostic paths. */
record YamlNode(String path, Map<String,Object> map) {
    static YamlNode file(Path dir,String name) throws IOException {
        return node(name,Settings.parse(dir.resolve(name)));
    }
    static YamlNode bundled(String name) {
        try (var in=new InputStreamReader(Objects.requireNonNull(YamlNode.class.getResourceAsStream("/"+name)),StandardCharsets.UTF_8)) {
            return node(name,Settings.parse(in,name));
        } catch (IOException ex) { throw new UncheckedIOException(ex); }
    }
    static YamlNode node(String name,Object value) {
        if (!(value instanceof Map<?,?> raw)) throw new IllegalArgumentException(name+" 必须是映射");
        var map=new LinkedHashMap<String,Object>();
        for (var e:raw.entrySet()) {
            if (!(e.getKey() instanceof String key) || key.isBlank() || e.getValue()==null || key.equals("<<"))
                throw new IllegalArgumentException(name+"."+e.getKey()+" 字段无效");
            map.put(key,e.getValue());
        }
        return new YamlNode(name,Collections.unmodifiableMap(map));
    }
    boolean has(String key) { return map.containsKey(key); }
    Set<String> keys() { return map.keySet(); }
    IllegalArgumentException bad(String key) { return new IllegalArgumentException(path+"."+key+" 缺失或不合法"); }
    YamlNode only(String... keys) {
        var known=Set.of(keys);
        for (var k:keys()) if (!known.contains(k)) throw bad(k);
        return this;
    }
    YamlNode child(String key) { return node(path+"."+key,map.get(key)); }
    String text(String key) {
        if (map.get(key) instanceof String s && !s.isBlank() && s.length()<=512) return s;
        throw bad(key);
    }
    boolean flag(String key,boolean fallback) {
        if (!has(key)) return fallback;
        if (map.get(key) instanceof Boolean b) return b;
        throw bad(key);
    }
    int number(String key,int low,int high) {
        if (map.get(key) instanceof Integer n && n>=low && n<=high) return n;
        throw bad(key);
    }
    List<?> list(String key) {
        if (map.get(key) instanceof List<?> l) return l;
        throw bad(key);
    }
    Set<String> strings(String key) {
        var result=new LinkedHashSet<String>();
        for (var v:list(key)) if (!(v instanceof String s) || !result.add(s)) throw bad(key);
        return Set.copyOf(result);
    }
    Map<String,String> texts(Set<String> expected) {
        for (String s:keys()) if (!expected.contains(s)) throw bad(s);
        var result=new HashMap<String,String>();
        for (String s:expected) result.put(s,text(s));
        return Map.copyOf(result);
    }
}
