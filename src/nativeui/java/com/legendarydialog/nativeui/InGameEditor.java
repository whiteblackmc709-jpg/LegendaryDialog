package com.legendarydialog.nativeui;

import com.legendarydialog.*;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.input.DialogInput;
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput;
import io.papermc.paper.registry.data.dialog.input.TextDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Live editor built with the native Dialog API itself (/legendarydialog editor &lt;id&gt;). It edits an in-memory copy
 * of the dialog's YAML (Bukkit keeps comments). The draft is parsed with the real {@link DialogParser} before every
 * save, a preview shows it without running any action, and a SHA-256 of the file as it was opened detects edits made
 * elsewhere (another admin, a text editor) so nothing is overwritten silently. Save is async + atomic, then hot-reloads.
 * Click keys: legendarydialog:e/&lt;action&gt;[/&lt;arg&gt;]; typed values come back as fields v1 v2 v3, dropdown t, slider w.
 */
final class InGameEditor {

    private static final class Session {
        final String id;
        final Path file;
        final YamlConfiguration yaml;
        volatile String baseHash;   // SHA-256 of the file text this session started from (or last wrote)
        boolean dirty;
        String notice;   // one-shot MiniMessage banner for the next screen

        Session(String id, Path file, YamlConfiguration yaml, String baseHash) { this.id = id; this.file = file; this.yaml = yaml; this.baseHash = baseHash; }
    }

    private final LegendaryDialogPlugin plugin;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();

    InGameEditor(LegendaryDialogPlugin plugin) { this.plugin = plugin; }

    void cleanup(UUID id) { sessions.remove(id); }

    /** Player's thread. Reads the file off-thread, then shows the main screen. */
    void open(Player p, String id) {
        DialogConfig cfg = plugin.config().dialog(id);
        if (cfg == null || id.equals("legendary_test")) { plugin.config().send(p, "dialog-not-found", "id", id); return; }
        if (plugin.manager().platform(p) != DialogRouter.Platform.NATIVE) { plugin.config().send(p, "editor-native-only"); return; }
        plugin.sched().async(() -> {
            try {
                YamlConfiguration yaml = new YamlConfiguration();
                String text = Files.readString(cfg.file());
                yaml.loadFromString(text);
                String hash = hash(text);
                plugin.sched().entity(p, () -> { Session s = new Session(id, cfg.file(), yaml, hash); sessions.put(p.getUniqueId(), s); main(p, s); });
            } catch (IOException | InvalidConfigurationException e) {
                plugin.sched().entity(p, () -> plugin.config().send(p, "editor-load-failed", "error", String.valueOf(e.getMessage())));
            }
        });
    }

    /** From the click event: snapshot the response now, continue on the player's thread. */
    void handle(Player p, String action, DialogResponseView view) {
        Map<String, String> v = new HashMap<>();
        if (view != null) {
            for (String k : new String[]{"v1", "v2", "v3", "t"}) if (view.getText(k) != null) v.put(k, view.getText(k));
            if (view.getFloat("w") != null) v.put("w", String.valueOf(Math.round(view.getFloat("w"))));
        }
        plugin.sched().entity(p, () -> dispatch(p, action, v));
    }

    // ================================================================ dispatch

    private void dispatch(Player p, String action, Map<String, String> v) {
        Session s = sessions.get(p.getUniqueId());
        if (!p.hasPermission("legendarydialog.editor")) return;
        if (s == null) { plugin.config().send(p, "editor-expired"); return; }
        String[] a = action.split("/", 2);
        String arg = a.length > 1 ? a[1] : "", first = firstMessage(s);
        ConfigurationSection y = s.yaml;
        switch (a[0]) {
            case "main" -> main(p, s);
            case "title" -> form(p, s, "Đổi tiêu đề", List.of(note("MiniMessage: gradient, hex, <bold>...")), List.of(field("v1", "Tiêu đề", s.yaml.getString("title", ""), 512, false)), List.of(btn("<#06D6A0>Áp dụng", "title_save")), "Hủy", "main");
            case "title_save" -> { y.set("title", v.getOrDefault("v1", "")); change(p, s, null, () -> main(p, s)); }
            case "body" -> form(p, s, "Nội dung dialog", List.of(note("Đoạn văn bản phía trên các nút.")), List.of(field("v1", "Nội dung", first == null ? "" : y.isList("body." + first + ".text") ? String.join("\n", y.getStringList("body." + first + ".text")) : y.getString("body." + first + ".text", ""), 1024, true)), List.of(btn("<#06D6A0>Áp dụng", "body_save")), "Hủy", "main");
            case "body_save" -> {
                String key = first == null ? "intro" : first;
                y.set("body." + key + ".type", "message");
                y.set("body." + key + ".text", v.getOrDefault("v1", ""));
                change(p, s, null, () -> main(p, s));
            }
            case "btn_list" -> list(p, s, "Quản lý nút", "buttons", "btn_edit", "＋ Thêm nút", "btn_add", "main", k -> " <#8892B0>— " + Util.esc(shorten(y.getString("buttons." + k + ".label", k))));
            case "in_list" -> list(p, s, "Quản lý ô nhập", "inputs", "in_edit", "＋ Thêm ô nhập", "in_add", "main", k -> " <#8892B0>(" + y.getString("inputs." + k + ".type", "text") + ")");
            case "btn_edit" -> {
                String b = "buttons." + arg;
                if (!y.isConfigurationSection(b)) { dispatch(p, "btn_list", v); return; }
                form(p, s, "Nút: " + Util.esc(arg), List.of(plain("Icon: ", y.getString(b + ".icon", "(chưa đặt)"))), List.of(
                        field("v1", "Nhãn", y.getString(b + ".label", arg), 256, false), field("v2", "Tooltip (nhiều dòng)", joined(y, b + ".tooltip"), 512, true),
                        field("v3", "Hành động (mỗi dòng 1 action, vd: [player] spawn)", String.join("\n", y.getStringList(b + ".actions")), 1024, true),
                        DialogInput.numberRange("w", Component.text("Độ rộng"), 50f, 400f).step(10f).initial((float) Math.max(50, Math.min(400, y.getInt(b + ".width", 150)))).width(300).build()),
                        List.of(btn("<#06D6A0>Lưu nút", "btn_save/" + arg), btn("Dùng item đang cầm làm icon", "btn_icon/" + arg), btn("<#EF476F>Xóa nút", "btn_del/" + arg)), "Quay lại", "btn_list");
            }
            case "btn_save" -> {
                List<String> acts = lines(v.getOrDefault("v3", ""));
                String bad = invalid(acts), b = "buttons." + arg;
                if (bad != null) { s.notice = "<#EF476F>Action không hợp lệ: <white>" + Util.esc(bad); dispatch(p, "btn_edit/" + arg, v); return; }
                y.set(b + ".label", v.getOrDefault("v1", arg));
                y.set(b + ".tooltip", v.getOrDefault("v2", "").isBlank() ? null : v.get("v2"));
                y.set(b + ".actions", acts);
                y.set(b + ".width", Integer.parseInt(v.getOrDefault("w", "150")));
                change(p, s, "<#06D6A0>Đã cập nhật nút <white>" + Util.esc(arg), () -> dispatch(p, "btn_list", v));
            }
            case "btn_icon" -> {
                ItemStack hand = p.getInventory().getItemInMainHand();
                if (hand.getType() == Material.AIR) s.notice = "<#EF476F>Hãy cầm một vật phẩm trên tay trước.";
                else {
                    y.set("buttons." + arg + ".icon", hand.getType().name());
                    y.set("buttons." + arg + ".custom_model_data", hand.getItemMeta() != null && hand.getItemMeta().hasCustomModelData() ? hand.getItemMeta().getCustomModelData() : null);
                    s.dirty = true;
                    s.notice = "<#06D6A0>Icon = <white>" + hand.getType().name();
                }
                dispatch(p, "btn_edit/" + arg, v);
            }
            case "btn_del" -> { y.set("buttons." + arg, null); change(p, s, "<#FFD166>Đã xóa nút <white>" + Util.esc(arg), () -> dispatch(p, "btn_list", v)); }
            case "btn_add" -> form(p, s, "Thêm nút", List.of(note("ID: chữ thường a-z 0-9 _ . -")), List.of(field("v1", "ID", "", 32, false), field("v2", "Nhãn", "", 256, false),
                    field("v3", "Hành động (mỗi dòng 1 action)", "[close]", 1024, true)), List.of(btn("<#06D6A0>Tạo nút", "btn_add_save")), "Hủy", "btn_list");
            case "btn_add_save" -> {
                String id = v.getOrDefault("v1", "").toLowerCase(Locale.ROOT).strip(), bad = invalid(lines(v.getOrDefault("v3", "")));
                if (!id.matches("[a-z0-9_.\\-]{1,32}") || y.isConfigurationSection("buttons." + id) || bad != null) {
                    s.notice = bad != null ? "<#EF476F>Action không hợp lệ: <white>" + Util.esc(bad) : "<#EF476F>ID không hợp lệ hoặc đã tồn tại.";
                    dispatch(p, "btn_add", v);
                    return;
                }
                List<String> acts = lines(v.getOrDefault("v3", ""));
                y.set("buttons." + id + ".label", v.getOrDefault("v2", "").isBlank() ? id : v.get("v2"));
                y.set("buttons." + id + ".actions", acts.isEmpty() ? List.of("[close]") : acts);
                change(p, s, "<#06D6A0>Đã tạo nút <white>" + id, () -> dispatch(p, "btn_list", v));
            }
            case "in_edit" -> {
                String i = "inputs." + arg;
                if (!y.isConfigurationSection(i)) { dispatch(p, "in_list", v); return; }
                form(p, s, "Ô nhập: " + Util.esc(arg), List.of(plain("Loại: ", y.getString(i + ".type", "text"))), List.of(field("v1", "Nhãn", y.getString(i + ".label", arg), 256, false),
                        field("v2", "Giá trị mặc định", String.valueOf(y.get(i + ".initial", "")), 256, false)), List.of(btn("<#06D6A0>Lưu", "in_save/" + arg), btn("<#EF476F>Xóa ô nhập", "in_del/" + arg)), "Quay lại", "in_list");
            }
            case "in_save" -> {
                y.set("inputs." + arg + ".label", v.getOrDefault("v1", arg));
                if (!v.getOrDefault("v2", "").isBlank()) y.set("inputs." + arg + ".initial", scalar(v.get("v2")));
                change(p, s, null, () -> dispatch(p, "in_list", v));
            }
            case "in_del" -> { y.set("inputs." + arg, null); change(p, s, "<#FFD166>Đã xóa ô nhập <white>" + Util.esc(arg), () -> dispatch(p, "in_list", v)); }
            case "in_add" -> {
                List<SingleOptionDialogInput.OptionEntry> types = new ArrayList<>();
                for (String t : List.of("text", "slider", "toggle", "dropdown")) types.add(SingleOptionDialogInput.OptionEntry.create(t, Component.text(t), types.isEmpty()));
                form(p, s, "Thêm ô nhập", List.of(note("Key: chữ, số, _ (dùng làm %input_key%)")), List.of(field("v1", "Key", "", 32, false), field("v2", "Nhãn", "", 256, false),
                        DialogInput.singleOption("t", Component.text("Loại"), types).width(200).build()), List.of(btn("<#06D6A0>Tạo ô nhập", "in_add_save")), "Hủy", "in_list");
            }
            case "in_add_save" -> {
                String key = v.getOrDefault("v1", "").strip(), type = v.getOrDefault("t", "text"), i = "inputs." + key;
                if (!key.matches("[a-zA-Z0-9_]{1,32}") || y.isConfigurationSection(i)) { s.notice = "<#EF476F>Key không hợp lệ hoặc đã tồn tại."; dispatch(p, "in_add", v); return; }
                y.set(i + ".type", type);
                y.set(i + ".label", v.getOrDefault("v2", "").isBlank() ? key : v.get("v2"));
                switch (type) {
                    case "slider" -> { y.set(i + ".min", 0); y.set(i + ".max", 100); y.set(i + ".initial", 0); y.set(i + ".step", 1); }
                    case "toggle" -> y.set(i + ".initial", false);
                    case "dropdown" -> { y.set(i + ".options.a", "Lựa chọn A"); y.set(i + ".options.b", "Lựa chọn B"); y.set(i + ".initial", "a"); }
                    default -> y.set(i + ".max_length", 32);
                }
                change(p, s, "<#06D6A0>Đã tạo ô nhập <white>" + key, () -> dispatch(p, "in_list", v));
            }
            case "save" -> save(p, s, false);
            case "save_force" -> save(p, s, true);
            case "reload" -> open(p, s.id);
            case "check" -> {
                List<String> warnings = new ArrayList<>();
                if (draft(s, warnings) != null) s.notice = warnings.isEmpty() ? "<#06D6A0>✔ Bản nháp hợp lệ, không có cảnh báo." : "<#FFD166>✔ Hợp lệ nhưng có " + warnings.size() + " cảnh báo: <white>" + Util.esc(clip(warnings.get(0), 110));
                main(p, s);
            }
            case "preview" -> {
                DialogConfig draft = draft(s, new ArrayList<>());
                if (draft == null) { main(p, s); return; }
                try {
                    p.showDialog(ModernNativeAdapter.preview(draft, p, plugin.manager().defaults(p, draft, Map.of())));
                } catch (RuntimeException e) {
                    s.notice = "<#EF476F>Không dựng được bản xem trước: <white>" + Util.esc(String.valueOf(e.getMessage()));
                    main(p, s);
                }
            }
            case "preview_end" -> main(p, s);
            case "exit" -> sessions.remove(p.getUniqueId());
            default -> { }
        }
    }

    /** Marks the session dirty, sets an optional banner and moves on. */
    private void change(Player p, Session s, String notice, Runnable next) {
        s.dirty = true;
        if (notice != null) s.notice = notice;
        next.run();
    }

    private void main(Player p, Session s) {
        ConfigurationSection b = s.yaml.getConfigurationSection("buttons"), i = s.yaml.getConfigurationSection("inputs");
        form(p, s, "<#00E5FF><bold>Editor</bold> <#A8B2D1>" + Util.esc(s.id), List.of(plain("Tiêu đề: ", s.yaml.getString("title", "")), plain("Loại: ", s.yaml.getString("type", "multi_action")),
                plain("Nút: ", (b == null ? 0 : b.getKeys(false).size()) + "   Ô nhập: " + (i == null ? 0 : i.getKeys(false).size())),
                Util.mm(s.dirty ? "<#FFD166>● Có thay đổi chưa lưu" : "<#06D6A0>● Đã đồng bộ với file"), Util.mm(validity(s))), List.of(),
                List.of(btn("✎ Đổi tiêu đề", "title"), btn("✎ Nội dung (body)", "body"), btn("▣ Quản lý nút", "btn_list"), btn("⌨ Quản lý ô nhập", "in_list"),
                        btn("◉ Xem trước (không chạy action)", "preview"), btn("✔ Kiểm tra bản nháp", "check"), btn("<#06D6A0>💾 Lưu & tải lại", "save")), "Thoát", "exit");
    }

    /** Generic list screen: one button per key of {@code section}, plus an "add" button. */
    private void list(Player p, Session s, String title, String section, String editAction, String addLabel, String addAction, String back, java.util.function.Function<String, String> suffix) {
        ConfigurationSection sec = s.yaml.getConfigurationSection(section);
        List<ActionButton> buttons = new ArrayList<>();
        if (sec != null) for (String k : sec.getKeys(false)) buttons.add(btn("▣ " + Util.esc(k) + suffix.apply(k), editAction + "/" + k));
        buttons.add(btn("<#06D6A0>" + addLabel, addAction));
        form(p, s, title, List.of(), List.of(), buttons, "Quay lại", back);
    }

    /**
     * Validates the draft with the real parser, then writes the file atomically off-thread and hot-reloads. Unless
     * {@code force}, a file that changed since the session opened is never overwritten: the admin chooses.
     */
    private void save(Player p, Session s, boolean force) {
        if (draft(s, new ArrayList<>()) == null) { main(p, s); return; }
        String data = s.yaml.saveToString();
        plugin.sched().async(() -> {
            try {
                if (!force && Files.exists(s.file) && !hash(Files.readString(s.file)).equals(s.baseHash)) {
                    plugin.sched().entity(p, () -> conflict(p, s));
                    return;
                }
                Path tmp = s.file.resolveSibling(s.file.getFileName() + ".tmp");
                Files.writeString(tmp, data);
                try { Files.move(tmp, s.file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE); }
                catch (AtomicMoveNotSupportedException e) { Files.move(tmp, s.file, StandardCopyOption.REPLACE_EXISTING); }
                s.baseHash = hash(data);
            } catch (IOException e) {
                plugin.sched().entity(p, () -> { s.notice = "<#EF476F>Không ghi được file: " + Util.esc(String.valueOf(e.getMessage())); main(p, s); });
                return;
            }
            plugin.config().reloadAsync().whenComplete((r, error) -> plugin.sched().entity(p, () -> {
                s.dirty = false;
                s.notice = error != null ? "<#EF476F>Đã lưu nhưng tải lại lỗi: " + Util.esc(String.valueOf(error.getMessage()))
                        : r.failed() > 0 ? "<#FFD166>Đã lưu, nhưng có " + r.failed() + " file lỗi (xem console)." : "<#06D6A0>Đã lưu và tải lại (" + r.ms() + " ms).";
                if (r != null) plugin.config().logProblems(r);
                main(p, s);
            }));
        });
    }

    private void conflict(Player p, Session s) {
        form(p, s, "<#FFD166>Xung đột phiên bản", List.of(note("File này đã bị thay đổi ở nơi khác (admin khác hoặc sửa tay) kể từ khi bạn mở editor."),
                        note("Ghi đè sẽ mất thay đổi đó. Tải lại sẽ bỏ bản nháp của bạn.")), List.of(),
                List.of(btn("<#EF476F>Ghi đè bằng bản nháp của tôi", "save_force"), btn("Tải lại từ file (bỏ bản nháp)", "reload")), "Quay lại", "main");
    }

    /** Parses the draft exactly like the plugin does on load. @return null (with a banner set) when it would be rejected. */
    private DialogConfig draft(Session s, List<String> warnings) {
        try {
            return DialogParser.parse(s.id, s.file, s.yaml, s.file.getFileName().toString(), warnings);
        } catch (IllegalArgumentException e) {
            s.notice = "<#EF476F>Bản nháp không hợp lệ, chưa ghi file: <white>" + Util.esc(String.valueOf(e.getMessage()));
            return null;
        }
    }

    private String validity(Session s) {
        List<String> warnings = new ArrayList<>();
        try {
            DialogParser.parse(s.id, s.file, s.yaml, s.file.getFileName().toString(), warnings);
            return warnings.isEmpty() ? "<#06D6A0>● Bản nháp hợp lệ" : "<#FFD166>● Hợp lệ, " + warnings.size() + " cảnh báo (bấm Kiểm tra)";
        } catch (IllegalArgumentException e) {
            return "<#EF476F>● Lỗi: <white>" + Util.esc(clip(String.valueOf(e.getMessage()), 110));
        }
    }

    private static String hash(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** A value that may be written as a string or as a YAML list of lines. */
    private static String joined(ConfigurationSection y, String path) {
        return y.isList(path) ? String.join("\n", y.getStringList(path)) : y.getString(path, "");
    }

    // ================================================================ helpers

    private void form(Player p, Session s, String title, List<Component> lines, List<DialogInput> inputs, List<ActionButton> buttons, String exitLabel, String exitAction) {
        List<DialogBody> body = new ArrayList<>();
        if (s.notice != null) { body.add(DialogBody.plainMessage(Util.mm(s.notice), 340)); s.notice = null; }
        lines.forEach(l -> body.add(DialogBody.plainMessage(l, 340)));
        DialogBase base = DialogBase.builder(Util.mm(title)).canCloseWithEscape(true).body(body).inputs(inputs).afterAction(DialogBase.DialogAfterAction.CLOSE).build();
        DialogType type = DialogType.multiAction(buttons).exitAction(btn(exitLabel, exitAction)).columns(1).build();
        p.showDialog(Dialog.create(b -> b.empty().base(base).type(type)));
    }

    private static ActionButton btn(String miniMessage, String action) {
        return ActionButton.builder(Util.mm(miniMessage)).width(260).action(DialogAction.customClick(Key.key(Util.NAMESPACE, "e/" + action), null)).build();
    }

    private static DialogInput field(String key, String label, String initial, int max, boolean multiline) {
        return DialogInput.text(key, Component.text(label)).width(380).initial(initial).maxLength(max)
                .multiline(multiline ? TextDialogInput.MultilineOptions.create(8, 120) : null).build();
    }

    private static Component note(String text) { return Component.text(text, NamedTextColor.GRAY); }
    private static Component plain(String label, String value) { return Component.text(label, NamedTextColor.GRAY).append(Component.text(value, NamedTextColor.WHITE)); }

    private static String firstMessage(Session s) {
        ConfigurationSection body = s.yaml.getConfigurationSection("body");
        if (body != null) for (String k : body.getKeys(false)) if (body.getString(k + ".type", "message").equalsIgnoreCase("message")) return k;
        return null;
    }

    private static List<String> lines(String text) {
        List<String> out = new ArrayList<>();
        for (String l : text.split("\\R")) if (!l.isBlank()) out.add(l.strip());
        return out;
    }

    private static String invalid(List<String> actions) {
        for (String a : actions) if (DialogConfig.Act.parse(a) == null) return a;
        return null;
    }

    private static Object scalar(String s) {
        String t = s.strip();
        if (t.equalsIgnoreCase("true") || t.equalsIgnoreCase("false")) return Boolean.parseBoolean(t);
        try { return Integer.parseInt(t); } catch (NumberFormatException e) { /* not an int */ }
        try { return Double.parseDouble(t); } catch (NumberFormatException e) { return t; }
    }

    /** Plain-text cut for banners (no MiniMessage parsing: error texts may contain angle brackets). */
    private static String clip(String s, int max) { return s.length() > max ? s.substring(0, max - 1) + "…" : s; }

    private static String shorten(String s) {
        String t = Util.plain(s);
        return t.length() > 28 ? t.substring(0, 27) + "…" : t;
    }
}
