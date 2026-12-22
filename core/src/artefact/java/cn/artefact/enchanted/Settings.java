package cn.artefact.enchanted;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.error.YAMLException;
import org.yaml.snakeyaml.representer.Representer;

record Settings(int inspectMaxLines, boolean testMode) {
    private static final Set<String> KEYS = Set.of("schema", "read-only", "inspect-max-lines");
    private static final Set<String> TEST_KEYS = Set.of("schema", "read-only", "inspect-max-lines", "test-mode");

    /** Only accessed by the server thread. Validation never replaces live settings. */
    static final class Manager {
        private final Path file;
        private Settings active;

        Manager(Path file) { this.file = file; }
        Settings current() { return active; }
        void validate() throws IOException { load(file); }
        void reload() throws IOException { active = load(file); }
    }

    static Settings load(Path file) throws IOException {
        Object doc = parse(file);
        return checked(doc);
    }

    static Object parse(Path file) throws IOException {
        try (Reader in=Files.newBufferedReader(file,StandardCharsets.UTF_8)) {
            return parse(in,file.getFileName().toString());
        }
    }
    static Object parse(Reader in,String name) {
        var options = new LoaderOptions();
        options.setAllowDuplicateKeys(false);
        options.setMaxAliasesForCollections(0);
        options.setCodePointLimit(262144);
        try {
            var output = new DumperOptions();
            var yaml = new Yaml(new SafeConstructor(options), new Representer(output), output, options);
            return yaml.load(in);
        } catch (YAMLException ex) {
            throw new IllegalArgumentException(name+" YAML 格式无效，检查缩进、重复键和类型。" + ex.getMessage(), ex);
        }
    }

    private static Settings checked(Object doc) {
            if (!(doc instanceof java.util.Map<?, ?> map)
                    || !(map.keySet().equals(KEYS) || map.keySet().equals(TEST_KEYS)))
                throw new IllegalArgumentException("检查 schema、read-only、inspect-max-lines 和可选的 test-mode");
            if (!Integer.valueOf(1).equals(map.get("schema")))
                throw new IllegalArgumentException("schema 必须为整数 1");
            Object mode = map.containsKey("test-mode") ? map.get("test-mode") : false;
            if (!(mode instanceof Boolean enabled) || !Boolean.valueOf(!enabled).equals(map.get("read-only")))
                throw new IllegalArgumentException("只读请用 read-only=true、test-mode=false，隔离服测试则两项反转");
            if (!(map.get("inspect-max-lines") instanceof Integer n) || n < 0 || n > 32)
                throw new IllegalArgumentException("inspect-max-lines 必须为 0 至 32 的整数");
            return new Settings(n, enabled);
    }
}
