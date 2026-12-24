package com.legendarydialog;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * config.yml + messages.yml + dialogs/*.yml. Everything lands in an immutable {@link Snapshot} swapped atomically,
 * so a reload never mutates live data. A broken file is reported with line/column and skipped, never fatal.
 */
public final class ConfigManager {

    public record Settings(boolean opActions, boolean overrideCommands, boolean bedrock, boolean legacy, String legacyMode,
                           int nativeMinProtocol, String nativeMinServer, String clickSound, String errorSound,
                           String successSound, boolean debug, String defaultLang, boolean perPlayerLang) { }

    /** {@code langs}: lang/<name>.yml keyed by lower-case file stem ("en_us", "vi_vn", "en"). */
    public record Snapshot(Map<String, DialogConfig> dialogs, Settings settings, YamlConfiguration messages,
                           Map<String, YamlConfiguration> langs) { }

    public record Result(int loaded, int failed, List<String> problems, long ms) { }

    private static final Pattern TEXT = Pattern.compile("\\{t:([A-Za-z0-9_.\\-]+)}");

    private final LegendaryDialogPlugin plugin;
    private final Path dir;
    private final YamlConfiguration defaultMessages = new YamlConfiguration();
    private volatile Snapshot snap;

    public ConfigManager(LegendaryDialogPlugin plugin) {
        this.plugin = plugin;
        this.dir = plugin.getDataFolder().toPath();
    }

    public Settings settings() { return snap.settings(); }
    public DialogConfig dialog(String id) { return id == null ? null : snap.dialogs().get(id.toLowerCase(Locale.ROOT)); }
    public Collection<DialogConfig> dialogs() { return snap.dialogs().values(); }

    // ---- messages: {key} is replaced with the (MiniMessage-escaped) value, {key_raw} is inserted as is.
    // Lookup order for a player: lang/<ll_cc>.yml, lang/<ll>.yml, lang/<language.default>.yml, messages.yml, bundled messages.yml.

    /** Client language of an audience (null for the console and anything that is not a player). */
    static Locale localeOf(Audience who) {
        if (!(who instanceof Player p)) return null;
        try { return p.locale(); } catch (RuntimeException | LinkageError e) { return null; }
    }

    /** @return the text for {@code key} in the best matching language, or null when no source has it. */
    public String text(Locale locale, String key) {
        Snapshot sn = snap;
        if (sn != null) {
            if (sn.settings().perPlayerLang() && locale != null) {
                String v = lang(sn, locale.toString().toLowerCase(Locale.ROOT), key);
                if (v == null) v = lang(sn, locale.getLanguage().toLowerCase(Locale.ROOT), key);
                if (v != null) return v;
            }
            String v = lang(sn, sn.settings().defaultLang(), key);
            if (v == null) v = sn.messages().getString(key);
            if (v != null) return v;
        }
        return defaultMessages.getString(key);
    }

    private static String lang(Snapshot sn, String name, String key) {
        YamlConfiguration y = name == null || name.isEmpty() ? null : sn.langs().get(name);
        return y == null ? null : y.getString(key);
    }

    public String raw(Locale locale, String key) {
        String v = text(locale, key);
        return v == null ? "<red>Missing message: " + key : v;
    }

    public String raw(Audience who, String key) { return raw(localeOf(who), key); }
    public String raw(String key) {
        String v = text(null, key);
        return v == null ? "<red>Missing message: " + key : v;
    }

    private String fill(String s, String... kv) {
        for (int i = 0; i + 1 < kv.length; i += 2) s = s.replace("{" + kv[i] + "}", kv[i].endsWith("_raw") ? kv[i + 1] : Util.esc(kv[i + 1]));
        return s;
    }

    public String msg(Audience who, String key, String... kv) { return fill(raw(who, key), kv); }
    public String msg(String key, String... kv) { return fill(raw(key), kv); }
    public Component comp(Audience who, String key, String... kv) { return Util.mm(msg(who, key, kv)); }
    public Component comp(String key, String... kv) { return Util.mm(msg(key, kv)); }
    public Component pre(Audience who, String key, String... kv) { return Util.mm(raw(who, "prefix") + msg(who, key, kv)); }
    public Component pre(String key, String... kv) { return Util.mm(raw("prefix") + msg(key, kv)); }
    public void send(Audience to, String key, String... kv) { to.sendMessage(pre(to, key, kv)); }

    /** Replaces {t:some.key} in dialog text with the viewer's translation (unknown keys stay visible as written). */
    public String translate(Locale locale, String text) {
        if (text.indexOf("{t:") < 0) return text;
        Matcher m = TEXT.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            String v = text(locale, m.group(1));
            m.appendReplacement(sb, Matcher.quoteReplacement(v == null ? m.group() : v));
        }
        return m.appendTail(sb).toString();
    }

    /**
     * For the bootstrap copy of G / ESC dialogs (no server, no player yet): {t:key} resolved in the default language
     * from the files on disk. Never throws.
     */
    public static UnaryOperator<String> bootTranslator(Path dir) {
        YamlConfiguration messages = new YamlConfiguration(), lang = new YamlConfiguration();
        try {
            Path cfgFile = dir.resolve("config.yml");
            String name = "";
            if (Files.isRegularFile(cfgFile)) {
                YamlConfiguration c = new YamlConfiguration();
                c.loadFromString(Files.readString(cfgFile));
                name = c.getString("language.default", "").strip().toLowerCase(Locale.ROOT);
            }
            Path msgFile = dir.resolve("messages.yml");
            if (Files.isRegularFile(msgFile)) messages.loadFromString(Files.readString(msgFile));
            Path langFile = dir.resolve("lang").resolve(name + ".yml");
            if (!name.isEmpty() && Files.isRegularFile(langFile)) lang.loadFromString(Files.readString(langFile));
        } catch (IOException | InvalidConfigurationException | RuntimeException ignored) {
            // translations are cosmetic: unresolved {t:...} simply stays visible
        }
        return text -> {
            if (text == null || text.indexOf("{t:") < 0) return text;
            Matcher m = TEXT.matcher(text);
            StringBuilder sb = new StringBuilder();
            while (m.find()) {
                String v = lang.getString(m.group(1), messages.getString(m.group(1)));
                m.appendReplacement(sb, Matcher.quoteReplacement(v == null ? m.group() : v));
            }
            return m.appendTail(sb).toString();
        };
    }

    // ---- loading
    /** Copies the bundled defaults; dialog samples only into an EMPTY folder so deleted samples never come back. */
    static void ensureDefaults(Path dir, ClassLoader cl) throws IOException {
        Files.createDirectories(dir.resolve("dialogs"));
        Files.createDirectories(dir.resolve("lang"));
        for (String f : List.of("config.yml", "messages.yml")) copy(cl, f, dir.resolve(f));
        try (Stream<Path> s = Files.list(dir.resolve("lang"))) {   // sample translation only into an EMPTY folder
            if (s.findAny().isEmpty()) copy(cl, "lang/en_us.yml", dir.resolve("lang/en_us.yml"));
        }
        boolean empty;
        try (Stream<Path> s = Files.list(dir.resolve("dialogs"))) { empty = s.findAny().isEmpty(); }
        if (empty) for (String f : List.of("quick_menu", "pay_form", "player_settings")) copy(cl, "dialogs/" + f + ".yml", dir.resolve("dialogs/" + f + ".yml"));
    }

    private static void copy(ClassLoader cl, String res, Path target) throws IOException {
        if (Files.exists(target)) return;
        try (InputStream in = cl.getResourceAsStream(res)) {
            if (in == null) throw new IOException("Missing bundled resource " + res);
            Files.copy(in, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static String resource(ClassLoader cl, String name) throws IOException {
        try (InputStream in = cl.getResourceAsStream(name)) {
            if (in == null) throw new IOException("Missing bundled resource " + name);
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** SnakeYAML messages contain "line X, column Y" plus the offending line. @return null when unreadable. */
    static YamlConfiguration yaml(Path file, Path base, List<String> problems) {
        String name = base.relativize(file).toString();
        try {
            YamlConfiguration y = new YamlConfiguration();
            y.loadFromString(Files.readString(file));
            return y;
        } catch (InvalidConfigurationException e) {
            problems.add(name + " has a YAML syntax error and was NOT loaded:\n    " + e.getMessage().replace("\n", "\n    "));
        } catch (IOException | RuntimeException e) {
            problems.add(name + " could not be read: " + e.getMessage());
        }
        return null;
    }

    /** Shared by the plugin and the bootstrapper (Quick Actions). Duplicate ids and broken files are skipped. */
    public static Map<String, DialogConfig> loadDialogs(Path dialogsDir, List<String> problems, int[] failed) {
        Map<String, DialogConfig> out = new LinkedHashMap<>();
        List<Path> files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(dialogsDir)) {
            walk.filter(p -> Files.isRegularFile(p) && (p.toString().endsWith(".yml") || p.toString().endsWith(".yaml"))).sorted().forEach(files::add);
        } catch (IOException e) {
            problems.add("Could not list dialogs folder: " + e.getMessage());
        }
        for (Path file : files) {
            String name = file.getFileName().toString(), rel = dialogsDir.relativize(file).toString();
            String id = name.substring(0, name.lastIndexOf('.')).toLowerCase(Locale.ROOT);
            YamlConfiguration y = out.containsKey(id) ? null : yaml(file, dialogsDir, problems);
            if (out.containsKey(id)) problems.add(rel + ": duplicate dialog id '" + id + "', file ignored");
            if (y == null) { failed[0]++; continue; }
            try {
                out.put(id, DialogParser.parse(id, file, y, rel, problems));
            } catch (IllegalArgumentException e) {
                problems.add(rel + " -> " + e.getMessage());
                failed[0]++;
            }
        }
        linkHubs(out, problems);
        return out;
    }

    /** A dialog_list hub gets one generated button per listed dialog (used by chest / Bedrock, and as the native fallback). */
    private static void linkHubs(Map<String, DialogConfig> all, List<String> problems) {
        for (DialogConfig hub : new ArrayList<>(all.values())) {
            if (hub.type() != DialogConfig.Type.DIALOG_LIST) continue;
            List<DialogConfig.Button> buttons = new ArrayList<>();
            for (String target : hub.dialogs()) {
                DialogConfig t = all.get(target);
                if (t == null) { problems.add(hub.id() + ".yml -> dialogs: '" + target + "' does not exist (or failed to load), skipped"); continue; }
                String label = t.externalTitle() != null && !t.externalTitle().isBlank() ? t.externalTitle() : t.title();
                buttons.add(new DialogConfig.Button(target, label, "", hub.buttonWidth(), "", null, -1, "", "", DialogConfig.Req.NONE,
                        DialogConfig.Req.NONE, List.of(new DialogConfig.Act("dialog", target)), false, "", ""));
            }
            all.put(hub.id(), hub.withButtons(buttons));
        }
    }

    public Result loadNow() {
        long start = System.currentTimeMillis();
        List<String> problems = new ArrayList<>();
        ClassLoader cl = plugin.getClass().getClassLoader();
        try {
            ensureDefaults(dir, cl);
            defaultMessages.loadFromString(resource(cl, "messages.yml"));
        } catch (IOException | InvalidConfigurationException e) {
            problems.add("Could not prepare default files: " + e.getMessage());
        }
        YamlConfiguration cfg = yaml(dir.resolve("config.yml"), dir, problems), msgs = yaml(dir.resolve("messages.yml"), dir, problems);
        if (cfg == null) cfg = new YamlConfiguration();
        String mode = cfg.getString("fallback.legacy.mode", "CHEST").toUpperCase(Locale.ROOT);
        Settings settings = new Settings(cfg.getBoolean("security.allow-op-actions", false), cfg.getBoolean("commands.override-existing", false),
                cfg.getBoolean("fallback.bedrock.enabled", true), cfg.getBoolean("fallback.legacy.enabled", true),
                Set.of("CHEST", "NOTICE", "NONE").contains(mode) ? mode : "CHEST", cfg.getInt("fallback.native-min-protocol", 771),
                cfg.getString("fallback.native-min-server", "1.21.7"), cfg.getString("sounds.click", "ui.button.click;1;1.2"),
                cfg.getString("sounds.error", "entity.villager.no;1;1.0"), cfg.getString("sounds.success", "entity.experience_orb.pickup;1;1.5"),
                cfg.getBoolean("debug", false), cfg.getString("language.default", "").strip().toLowerCase(Locale.ROOT), cfg.getBoolean("language.per-player", true));

        int[] failed = {0};
        Map<String, DialogConfig> dialogs = loadDialogs(dir.resolve("dialogs"), problems, failed);
        int loaded = dialogs.size();
        try { // built-in demo for /legendarydialog test; never written to disk
            YamlConfiguration t = new YamlConfiguration();
            t.loadFromString(resource(cl, "internal/test.yml"));
            dialogs.put("legendary_test", DialogParser.parse("legendary_test", dir.resolve("legendary_test.yml"), t, "internal/test.yml", new ArrayList<>()));
        } catch (IOException | InvalidConfigurationException | IllegalArgumentException e) {
            problems.add("internal test dialog unavailable: " + e.getMessage());
        }
        snap = new Snapshot(Collections.unmodifiableMap(dialogs), settings, msgs == null ? new YamlConfiguration() : msgs, loadLangs(problems));
        return new Result(loaded, failed[0], problems, System.currentTimeMillis() - start);
    }

    /** lang/*.yml: a broken file is reported and skipped; the player simply falls back to the next language. */
    private Map<String, YamlConfiguration> loadLangs(List<String> problems) {
        Map<String, YamlConfiguration> out = new LinkedHashMap<>();
        Path langDir = dir.resolve("lang");
        if (!Files.isDirectory(langDir)) return Collections.unmodifiableMap(out);
        try (Stream<Path> walk = Files.list(langDir)) {
            for (Path f : walk.filter(p -> Files.isRegularFile(p) && p.toString().endsWith(".yml")).sorted().toList()) {
                YamlConfiguration y = yaml(f, dir, problems);
                String name = f.getFileName().toString();
                if (y != null) out.put(name.substring(0, name.length() - 4).toLowerCase(Locale.ROOT), y);
            }
        } catch (IOException e) {
            problems.add("Could not list lang folder: " + e.getMessage());
        }
        return Collections.unmodifiableMap(out);
    }

    /** Parses off-thread, then runs the post-swap hook on the global thread. */
    public CompletableFuture<Result> reloadAsync() {
        CompletableFuture<Result> f = new CompletableFuture<>();
        plugin.sched().async(() -> {
            try {
                Result r = loadNow();
                plugin.sched().global(() -> {
                    try { plugin.onConfigSwapped(); } finally { f.complete(r); }
                });
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });
        return f;
    }

    public void logProblems(Result r) {
        r.problems().forEach(plugin.getLogger()::warning);
    }
}
