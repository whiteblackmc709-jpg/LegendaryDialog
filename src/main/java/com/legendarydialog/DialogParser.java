package com.legendarydialog;

import com.legendarydialog.DialogConfig.*;
import org.bukkit.configuration.ConfigurationSection;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * YAML -> immutable model. Touches no server state (the bootstrapper uses it too). Problems that only affect one
 * component become warnings and that component is skipped; a missing title or bad enum rejects the whole file.
 */
public final class DialogParser {

    private static final Pattern ID = Pattern.compile("[a-z0-9_.\\-]+"), KEY = Pattern.compile("[a-zA-Z0-9_]+"), CMD = Pattern.compile("[a-z0-9_\\-]+");
    private static final Pattern TEMPLATE_VAR = Pattern.compile("\\$\\(([A-Za-z0-9_]+)\\)");

    private final String file;
    private final List<String> warnings;

    private DialogParser(String file, List<String> warnings) {
        this.file = file;
        this.warnings = warnings;
    }

    public static DialogConfig parse(String id, Path path, ConfigurationSection r, String fileName, List<String> warnings) {
        return new DialogParser(fileName, warnings).dialog(id, path, r);
    }

    private DialogConfig dialog(String id, Path path, ConfigurationSection r) {
        if (!ID.matcher(id).matches()) throw new IllegalArgumentException("dialog id '" + id + "' (file name) may only contain a-z 0-9 _ . -");
        String title = str(r, "title", null);
        if (title == null || title.isBlank()) throw new IllegalArgumentException("title: is required");
        int bw = num(r, "button_width", 150, 1, 1024);

        List<Input> inputs = new ArrayList<>();
        kids(r, "inputs").forEach((key, s) -> {
            if (!KEY.matcher(key).matches()) warn("inputs." + key, "input key may only contain letters, digits and _, skipped");
            else { Input in = input(key, s, "inputs." + key); if (in != null) inputs.add(in); }
        });
        List<Button> buttons = new ArrayList<>();
        kids(r, "buttons").forEach((key, s) -> {
            if (!ID.matcher(key).matches()) warn("buttons." + key, "button id must be lowercase a-z 0-9 _ . -, skipped");
            else buttons.add(button(key, s, "buttons." + key, bw, true));
        });
        ConfigurationSection exit = r.getConfigurationSection("exit_button");
        List<String> commands = new ArrayList<>();
        for (String c : r.getStringList("commands")) {
            String cmd = c.strip().toLowerCase(Locale.ROOT).replaceFirst("^/", "");
            if (CMD.matcher(cmd).matches()) commands.add(cmd); else warn("commands", "invalid command name '" + c + "' skipped");
        }
        Type type = en(Type.class, r.getString("type", "multi_action"), "type");
        List<String> hub = new ArrayList<>();
        for (String d : r.getStringList("dialogs")) {
            String target = d.strip().toLowerCase(Locale.ROOT);
            if (!ID.matcher(target).matches()) warn("dialogs", "invalid dialog id '" + d + "' skipped");
            else if (target.equals(id)) warn("dialogs", "a hub cannot list itself, '" + d + "' skipped");
            else if (!hub.contains(target)) hub.add(target);
        }
        if (type == Type.DIALOG_LIST && hub.isEmpty()) throw new IllegalArgumentException("dialogs: type dialog_list needs at least one dialog id");
        return new DialogConfig(id, path, title, r.getString("external_title"), type,
                Math.max(1, r.getInt("columns", 2)), bw, r.getBoolean("can_close_with_escape", true), r.getBoolean("pause", false),
                en(After.class, r.getString("after_action", "close"), "after_action"), body(r, "body"), body(r, "static_body"), List.copyOf(inputs),
                List.copyOf(buttons), exit == null ? null : button(DialogConfig.EXIT, exit, "exit_button", bw, false),
                req(r.getConfigurationSection("open_requirement"), "open_requirement"), acts(r.getStringList("on_open"), "on_open"),
                List.copyOf(commands), r.getString("permission", ""), r.getBoolean("quick_action", false), r.getBoolean("pause_menu", false),
                num(r, "legacy.rows", 0, 0, 6), r.getBoolean("registry", false), List.copyOf(hub));
    }

    private List<Part> body(ConfigurationSection r, String base) {
        List<Part> out = new ArrayList<>();
        kids(r, base).forEach((key, s) -> {
            String kind = s.getString("type", "message").toLowerCase(Locale.ROOT);
            if (kind.equals("message")) out.add(new Msg(str(s, "text", ""), num(s, "width", 300, 1, 1024)));
            else if (kind.equals("item")) out.add(new Item(s.getString("material", "STONE"), s.contains("custom_model_data") ? s.getInt("custom_model_data") : null,
                    s.getString("skull"), s.getString("texture"), str(s, "description", ""), num(s, "width", 16, 1, 256), num(s, "height", 16, 1, 256),
                    s.getBoolean("decorations", true), s.getBoolean("tooltip", true)));
            else warn(base + "." + key + ".type", "unknown body type '" + kind + "' (use message|item), skipped");
        });
        return out;
    }

    private Input input(String key, ConfigurationSection s, String path) {
        String kind = s.getString("type", "text").toLowerCase(Locale.ROOT), label = str(s, "label", key);
        int width = num(s, "width", 200, 1, 1024);
        switch (kind) {
            case "text":
                return new Text(key, label, width, s.getBoolean("label_visible", true), s.getString("initial", ""), num(s, "max_length", 64, 1, 512),
                        s.getBoolean("multiline", false), Math.max(1, s.getInt("max_lines", 4)), num(s, "height", 80, 1, 512), s.getString("placeholder", ""),
                        check(s.getConfigurationSection("validation"), path + ".validation"));
            case "slider":
                float min = (float) s.getDouble("min", 0), max = (float) s.getDouble("max", 100), step = (float) s.getDouble("step", 1);
                if (min >= max) throw new IllegalArgumentException(path + ": slider min must be lower than max");
                if (step <= 0) throw new IllegalArgumentException(path + ".step: must be positive");
                return new Slider(key, label, width, min, max, (float) Math.max(min, Math.min(max, s.getDouble("initial", min))), step, s.getString("format", "options.generic_value"));
            case "toggle": case "boolean":
                return new Toggle(key, label, String.valueOf(s.get("initial", "false")), s.getString("on_true", "true"), s.getString("on_false", "false"));
            case "dropdown": case "select":
                List<Opt> options = new ArrayList<>();
                ConfigurationSection os = s.getConfigurationSection("options");
                if (os != null) for (String k : os.getKeys(false)) options.add(new Opt(k, os.getString(k, k)));
                if (options.isEmpty()) throw new IllegalArgumentException(path + ".options: at least one option is required");
                return new Drop(key, label, width, List.copyOf(options), s.getString("initial", options.get(0).id()));
            default:
                warn(path + ".type", "unknown input type '" + kind + "' (text|slider|toggle|dropdown), skipped");
                return null;
        }
    }

    private Check check(ConfigurationSection s, String path) {
        if (s == null) return Check.NONE;
        Kind kind = Kind.NONE;
        Pattern regex = null;
        try {
            kind = Kind.valueOf(s.getString("type", "none").toUpperCase(Locale.ROOT));
            if (kind == Kind.REGEX) regex = Pattern.compile(s.getString("regex", ".*"));
        } catch (IllegalArgumentException e) { // PatternSyntaxException is one too
            warn(path, (e instanceof PatternSyntaxException p ? "invalid regex: " + p.getDescription() : "unknown type, use none|integer|double|money|player|regex") + " - validation disabled");
            kind = Kind.NONE;
        }
        return new Check(kind, regex, s.getDouble("min"), s.getDouble("max"), s.contains("min"), s.contains("max"),
                s.getBoolean("required", true), s.getBoolean("not_self", false), s.getString("error", ""));
    }

    private Button button(String id, ConfigurationSection s, String path, int defaultWidth, boolean validate) {
        List<Act> actions = acts(s.getStringList("actions"), path + ".actions");
        // command: "pay $(target) $(amount)" is a client-side command template on native dialogs. Every other renderer
        // (chest / Bedrock) has no such thing, so it becomes the equivalent [player] action with %input_x% values.
        String command = s.getString("command", "").strip();
        if (command.startsWith("/")) command = command.substring(1);
        if (command.indexOf('\n') >= 0 || command.indexOf('[') == 0) {
            warn(path + ".command", "must be a single command line (use actions: for several steps), ignored");
            command = "";
        }
        if (!command.isEmpty() && actions.isEmpty()) actions = List.of(new Act("player", TEMPLATE_VAR.matcher(command).replaceAll("%input_$1%")));
        return new Button(id, str(s, "label", id), str(s, "tooltip", ""), num(s, "width", defaultWidth, 1, 1024), s.getString("icon", ""),
                s.contains("custom_model_data") ? s.getInt("custom_model_data") : null, s.getInt("slot", -1), s.getString("url", ""), s.getString("copy", ""),
                req(s.getConfigurationSection("view_requirement"), path + ".view_requirement"), req(s.getConfigurationSection("click_requirement"), path + ".click_requirement"),
                actions, s.getBoolean("validate", validate), s.getString("item_model", ""), command);
    }

    private Req req(ConfigurationSection s, String path) {
        List<String> checks = s == null ? List.of() : s.getStringList("requirements").stream().filter(c -> !c.isBlank()).toList();
        if (checks.isEmpty()) return Req.NONE;
        String mode = s.getString("mode", "HIDE").toUpperCase(Locale.ROOT);
        if (!mode.equals("HIDE") && !mode.equals("LOCK")) warn(path + ".mode", "use HIDE or LOCK, defaulting to HIDE");
        return new Req(checks, mode.equals("LOCK"), str(s, "deny_reason", ""), acts(s.getStringList("deny_actions"), path + ".deny_actions"));
    }

    private List<Act> acts(List<String> lines, String path) {
        List<Act> out = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            Act a = Act.parse(lines.get(i));
            if (a == null) warn(path + "[" + i + "]", "invalid action '" + lines.get(i) + "' (expected [type] argument; known: " + String.join(", ", DialogManager.ACTIONS.keySet().stream().sorted().toList()) + "), skipped");
            else out.add(a);
        }
        return List.copyOf(out);
    }

    // ---- generic readers
    /** Child sections of {@code key} in file order; non-sections are warned about and skipped. */
    private Map<String, ConfigurationSection> kids(ConfigurationSection r, String key) {
        Map<String, ConfigurationSection> out = new LinkedHashMap<>();
        ConfigurationSection sec = r.getConfigurationSection(key);
        if (sec != null) for (String k : sec.getKeys(false)) {
            ConfigurationSection c = sec.getConfigurationSection(k);
            if (c == null) warn(key + "." + k, "must be a section, skipped"); else out.put(k, c);
        }
        return out;
    }

    private static String str(ConfigurationSection s, String key, String def) {
        return s.isList(key) ? String.join("\n", s.getStringList(key)) : s.getString(key, def);
    }

    private static int num(ConfigurationSection s, String key, int def, int lo, int hi) {
        return Math.max(lo, Math.min(hi, s.getInt(key, def)));
    }

    private static <E extends Enum<E>> E en(Class<E> type, String value, String path) {
        try {
            return Enum.valueOf(type, value.toUpperCase(Locale.ROOT).replace('-', '_'));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(path + ": '" + value + "' is invalid, expected one of "
                    + String.join("|", java.util.Arrays.stream(type.getEnumConstants()).map(x -> x.name().toLowerCase(Locale.ROOT)).toList()));
        }
    }

    private void warn(String path, String message) {
        warnings.add(file + " -> " + path + ": " + message);
    }
}
