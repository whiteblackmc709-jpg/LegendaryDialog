package com.legendarydialog;

import com.legendarydialog.DialogConfig.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The single, platform-independent core: placeholders, requirements, validation, actions, per-player settings and
 * sessions. Renderers (native / chest / Bedrock) only draw a dialog and hand the typed values back to
 * {@link #submit}, so none of this logic exists twice.
 */
public final class DialogManager {

    public enum Mode { FRESH, PUSH, REPLACE }   // FRESH clears Back history, PUSH remembers the current dialog, REPLACE redraws

    public record Opts(Map<String, String> prefill, Component error, Mode mode, boolean runOnOpen) { }

    private static final class Session {
        volatile String current;
        volatile long lastSubmit;
        /** Bumped whenever a dialog is (re)opened or closed; lets submit() notice that nothing followed a click. */
        final AtomicInteger epoch = new AtomicInteger();
        final Deque<String> history = new ArrayDeque<>();
    }

    /** Aborts the remaining actions, optionally telling the player why (message key). */
    private static final class Stop extends RuntimeException {
        final String key;
        Stop(String key) { super(null, null, false, false); this.key = key; }
    }

    private static final Stop STOP = new Stop(null);
    private static final Runnable NOOP = () -> { };
    private static final Pattern SETTING = Pattern.compile("%legendarydialog_setting_([A-Za-z0-9_.\\-]+)%");
    private static final Pattern NEGATED = Pattern.compile("(?i)(permission|group):.*");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}§]");
    private static final UnaryOperator<String> STRICT = v -> {   // console/op: an input may only ever be ONE argument
        if (v.chars().anyMatch(Character::isWhitespace)) throw new Stop("unsafe-input");
        return v;
    };

    /** Action dispatch table (argument already placeholder-substituted). Its keys are the valid action names. */
    static final Map<String, BiConsumer<Player, String>> ACTIONS = Map.ofEntries(
            e("player", (p, a) -> p.performCommand(slash(a))),
            e("console", (p, a) -> P().sched().global(() -> Bukkit.dispatchCommand(Bukkit.getConsoleSender(), slash(a)))),
            e("op", (p, a) -> {
                if (!P().config().settings().opActions()) {
                    P().getLogger().warning("[op] action blocked (set security.allow-op-actions: true in config.yml to allow it).");
                    throw STOP;
                }
                boolean was = p.isOp();
                try { if (!was) p.setOp(true); p.performCommand(slash(a)); } finally { if (!was) p.setOp(false); }
            }),
            e("dialog", (p, a) -> P().manager().next(p, a.strip())),
            e("close", (p, a) -> P().manager().close(p)),
            e("back", (p, a) -> P().manager().back(p)),
            e("refresh", (p, a) -> P().manager().refresh(p)),
            e("message", (p, a) -> p.sendMessage(Util.mm(a))),
            e("actionbar", (p, a) -> p.sendActionBar(Util.mm(a))),
            e("title", (p, a) -> {   // title;subtitle;fadeIn;stay;fadeOut (ticks)
                String[] x = a.split(";", -1);
                long[] t = {10, 70, 20};
                for (int i = 0; i < 3 && i + 2 < x.length; i++) t[i] = number(x[i + 2], t[i]);
                p.showTitle(Title.title(Util.mm(x[0]), Util.mm(x.length > 1 ? x[1] : ""), Title.Times.times(
                        Duration.ofMillis(t[0] * 50), Duration.ofMillis(t[1] * 50), Duration.ofMillis(t[2] * 50))));
            }),
            e("sound", (p, a) -> Util.sound(p, P().config().settings(), a)),
            e("server", (p, a) -> {   // BungeeCord channel is understood by Velocity too
                if (a.isBlank()) throw STOP;
                try (ByteArrayOutputStream b = new ByteArrayOutputStream(); DataOutputStream o = new DataOutputStream(b)) {
                    o.writeUTF("Connect");
                    o.writeUTF(a.strip());
                    p.sendPluginMessage(P(), "BungeeCord", b.toByteArray());
                } catch (IOException ex) { throw STOP; }
            }),
            e("give_money", (p, a) -> money(p, a, true)),
            e("take_money", (p, a) -> money(p, a, false)),
            e("url", (p, a) -> {
                String url = a.strip();
                if (!url.startsWith("http://") && !url.startsWith("https://")) throw STOP;
                p.sendMessage(P().config().pre(p, "click-to-open", "url", url).clickEvent(ClickEvent.openUrl(url)).hoverEvent(HoverEvent.showText(Component.text(url))));
            }),
            e("clipboard", (p, a) -> p.sendMessage(P().config().pre(p, "click-to-copy").clickEvent(ClickEvent.copyToClipboard(a)).hoverEvent(HoverEvent.showText(Component.text(a))))),
            e("setting", (p, a) -> { String[] x = pair(a); P().manager().saveSetting(p, x[0], Boolean.parseBoolean(x[1])); }),
            e("perm_set", (p, a) -> {
                String[] x = pair(a);
                if (!P().hooks().setPermission(p.getUniqueId(), x[0], Boolean.parseBoolean(x[1]))) throw new Stop("luckperms-unavailable");
            }),
            e("delay", (p, a) -> { }));   // handled by run() before the table is consulted

    private final LegendaryDialogPlugin plugin;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, Boolean>> settings = new ConcurrentHashMap<>();
    private final NamespacedKey settingsKey;

    DialogManager(LegendaryDialogPlugin plugin) {
        this.plugin = plugin;
        this.settingsKey = new NamespacedKey(plugin, "settings");
    }

    private static Map.Entry<String, BiConsumer<Player, String>> e(String k, BiConsumer<Player, String> f) { return Map.entry(k, f); }
    private static LegendaryDialogPlugin P() { return LegendaryDialogPlugin.get(); }
    private static String slash(String c) { c = c.strip(); return c.startsWith("/") ? c.substring(1) : c; }
    private static long number(String s, long def) { try { return Long.parseLong(s.strip()); } catch (NumberFormatException ex) { return def; } }
    private static String[] pair(String a) { String[] x = a.strip().split("\\s+", 2); if (x.length < 2) throw STOP; x[1] = x[1].strip(); return x; }

    private static void money(Player p, String arg, boolean give) {
        Hooks h = P().hooks();
        if (!h.hasEconomy()) throw new Stop("economy-unavailable");
        double amount;
        try { amount = Double.parseDouble(arg.strip().replace(",", "")); } catch (NumberFormatException ex) { throw STOP; }
        if (!(amount > 0) || Double.isInfinite(amount)) throw STOP;
        if (give) { if (!h.deposit(p, amount)) throw STOP; }
        else if (h.balance(p) < amount || !h.withdraw(p, amount)) throw new Stop("not-enough-money");
    }

    // ================================================================ text & conditions

    /**
     * Order matters (security): internal + PlaceholderAPI placeholders first, typed %input_x% values LAST, so a
     * player can never smuggle a PAPI placeholder or a MiniMessage tag in through a form.
     */
    public String fmt(Player p, String text, Map<String, String> in, UnaryOperator<String> inputFilter) {
        if (text == null || text.isEmpty()) return "";
        ConfigManager cfg = plugin.config();
        String s = cfg.translate(ConfigManager.localeOf(p), text).replace("{prefix}", cfg.raw(p, "prefix"));
        if (p != null) {
            s = s.replace("{player}", p.getName()).replace("{uuid}", p.getUniqueId().toString()).replace("{world}", p.getWorld().getName());
            Matcher m = SETTING.matcher(s);
            StringBuilder sb = new StringBuilder();
            while (m.find()) m.appendReplacement(sb, String.valueOf(setting(p.getUniqueId(), m.group(1))));
            s = plugin.hooks().papi(p, m.appendTail(sb).toString());
        }
        if (in != null) for (Map.Entry<String, String> en : in.entrySet()) {
            String v = inputFilter.apply(en.getValue() == null ? "" : en.getValue());
            s = s.replace("%input_" + en.getKey() + "%", v).replace("{input_" + en.getKey() + "}", v);
        }
        return s;
    }

    public String fmt(Player p, String text, Map<String, String> in) { return fmt(p, text, in, UnaryOperator.identity()); }
    public Component comp(Player p, String text, Map<String, String> in) { return Util.mm(fmt(p, text, in, Util::esc)); }

    /** All checks of a requirement group must pass; an unreadable check fails closed. */
    public boolean test(Player p, Req r, Map<String, String> in) {
        for (String c : r.checks()) {
            String s = c.strip();
            boolean neg = s.startsWith("!") && NEGATED.matcher(s.substring(1).stripLeading()).matches();
            if (neg) s = s.substring(1).stripLeading();
            boolean ok;
            if (s.regionMatches(true, 0, "permission:", 0, 11)) ok = p.hasPermission(fmt(p, s.substring(11).strip(), in)) != neg;
            else if (s.regionMatches(true, 0, "group:", 0, 6)) ok = p.hasPermission("group." + fmt(p, s.substring(6).strip(), in)) != neg;
            else try {
                ok = Expr.test(fmt(p, s, in), vars(p));
            } catch (RuntimeException ex) {
                plugin.getLogger().warning("Requirement '" + c + "' could not be evaluated (treated as FAILED): " + ex.getMessage());
                ok = false;
            }
            if (!ok) return false;
        }
        return true;
    }

    private Function<String, Object> vars(Player p) {
        return name -> switch (name) {
            case "money", "balance" -> plugin.hooks().balance(p);
            case "world" -> p.getWorld().getName();
            case "player" -> p.getName();
            case "online" -> (double) Bukkit.getOnlinePlayers().size();
            case "level" -> (double) p.getLevel();
            case "health" -> p.getHealth();
            case "food" -> (double) p.getFoodLevel();
            default -> null;
        };
    }

    // ================================================================ input values

    /** Initial value of EVERY input (prefill wins). The only place this is computed; all renderers use it. */
    public Map<String, String> defaults(Player p, DialogConfig cfg, Map<String, String> prefill) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Input in : cfg.inputs()) {
            String v = prefill.get(in.key());
            if (in instanceof Drop d) {
                String want = v != null ? v : d.initial();
                v = d.options().stream().anyMatch(o -> o.id().equals(want)) ? want : d.options().get(0).id();
            } else if (v == null) {
                if (in instanceof Text t) v = fmt(p, t.initial(), prefill);
                else if (in instanceof Slider s) v = s.initial() == Math.rint(s.initial()) ? String.valueOf((long) s.initial()) : String.valueOf(s.initial());
                else v = String.valueOf(test(p, Req.of(((Toggle) in).initial()), prefill));
            }
            out.put(in.key(), v);
        }
        return out;
    }

    /** Sanitizes raw client values: strips control chars, trims, normalises toggles and money ("50k" -> "50000"). */
    private Map<String, String> normalize(DialogConfig cfg, Map<String, String> raw) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Input in : cfg.inputs()) {
            String v = CONTROL.matcher(raw.getOrDefault(in.key(), "")).replaceAll("").strip();
            if (in instanceof Toggle) v = String.valueOf(Boolean.parseBoolean(v));
            else if (in instanceof Text t && t.check().kind() == Kind.MONEY) {
                Double m = Expr.money(v);
                if (m != null) v = m == Math.rint(m) && m < 1e15 ? String.valueOf(m.longValue()) : java.math.BigDecimal.valueOf(m).stripTrailingZeros().toPlainString();
            }
            out.put(in.key(), v);
        }
        return out;
    }

    /** The client is never trusted: bounds, option ids and lengths are re-checked. @return a MiniMessage error or null. */
    private String validate(Player p, DialogConfig cfg, Map<String, String> v) {
        ConfigManager c = plugin.config();
        for (Input in : cfg.inputs()) {
            String s = v.getOrDefault(in.key(), ""), label = Util.plain(in.label());
            if (in instanceof Text t) {
                if (s.length() > t.max()) return c.msg(p, "validation-too-long", "label", label, "max", String.valueOf(t.max()));
                String err = checkText(p, t, s, label);
                if (err != null) return err;
            } else if (in instanceof Slider sl) {
                double d;
                try { d = Double.parseDouble(s); } catch (NumberFormatException ex) { d = Double.NaN; }
                if (Double.isNaN(d) || d < sl.min() - 1e-3 || d > sl.max() + 1e-3) return c.msg(p, "validation-range", "label", label, "min", n(sl.min()), "max", n(sl.max()));
            } else if (in instanceof Drop d && d.options().stream().noneMatch(o -> o.id().equals(s))) {
                return c.msg(p, "validation-option", "label", label);
            }
        }
        return null;
    }

    private String checkText(Player p, Text t, String v, String label) {
        Check k = t.check();
        ConfigManager c = plugin.config();
        if (v.isEmpty()) return k.required() && k.kind() != Kind.NONE ? custom(k, c.msg(p, "validation-required", "label", label)) : null;
        double num = Double.NaN;
        switch (k.kind()) {
            case INTEGER:
                try { num = Long.parseLong(v); } catch (NumberFormatException ex) { return custom(k, c.msg(p, "validation-integer", "label", label, "input", v)); }
                break;
            case DOUBLE:
                try { num = Double.parseDouble(v); } catch (NumberFormatException ex) { num = Double.NaN; }
                if (Double.isNaN(num) || Double.isInfinite(num)) return custom(k, c.msg(p, "validation-number", "label", label, "input", v));
                break;
            case MONEY:
                Double m = Expr.money(v);
                if (m == null || m <= 0) return custom(k, c.msg(p, "validation-money", "label", label, "input", v));
                num = m;
                break;
            case PLAYER:
                Player target = Bukkit.getPlayerExact(v);
                if (target == null) return custom(k, c.msg(p, "validation-player", "label", label, "input", v));
                return k.notSelf() && target.getUniqueId().equals(p.getUniqueId()) ? c.msg(p, "validation-self", "label", label) : null;
            case REGEX:
                return k.regex().matcher(v).matches() ? null : custom(k, c.msg(p, "validation-regex", "label", label, "input", v));
            default:
                return null;
        }
        boolean out = (k.hasMin() && num < k.min()) || (k.hasMax() && num > k.max());
        return out ? custom(k, c.msg(p, "validation-range", "label", label, "min", k.hasMin() ? n(k.min()) : "-∞", "max", k.hasMax() ? n(k.max()) : "∞")) : null;
    }

    private static String custom(Check k, String fallback) { return k.error() == null || k.error().isBlank() ? fallback : k.error(); }
    private static String n(double d) { return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d); }

    // ================================================================ per-player settings (%legendarydialog_setting_x%)

    /** Unset settings are ON. Backed by a cache so PlaceholderAPI can read from any thread (Folia-safe). */
    public boolean setting(UUID id, String key) {
        Map<String, Boolean> m = settings.get(id);
        Boolean v = m == null ? null : m.get(key.toLowerCase());
        return v == null || v;
    }

    /** Call on the player's thread (join event). */
    void loadSettings(Player p) {
        Map<String, Boolean> m = new ConcurrentHashMap<>();
        String raw = p.getPersistentDataContainer().get(settingsKey, PersistentDataType.STRING);
        if (raw != null) for (String part : raw.split(";")) {
            int eq = part.indexOf('=');
            if (eq > 0) m.put(part.substring(0, eq), part.substring(eq + 1).equals("1"));
        }
        settings.put(p.getUniqueId(), m);
    }

    void saveSetting(Player p, String key, boolean value) {
        Map<String, Boolean> m = settings.computeIfAbsent(p.getUniqueId(), k -> new ConcurrentHashMap<>());
        m.put(key.toLowerCase(), value);
        StringBuilder sb = new StringBuilder();
        m.forEach((k, v) -> sb.append(k).append('=').append(v ? '1' : '0').append(';'));
        p.getPersistentDataContainer().set(settingsKey, PersistentDataType.STRING, sb.toString());
    }

    // ================================================================ opening (thread-safe)

    public DialogRouter.Platform platform(Player p) { return plugin.router().route(p); }

    public void open(Player p, String id) { open(p, id, Map.of()); }

    public void open(Player p, String id, Map<String, String> prefill) { launch(p, id, new Opts(Map.copyOf(prefill), null, Mode.FRESH, true)); }

    /** From inside a dialog: remembers the current one so [back] works. */
    public void next(Player p, String id) { launch(p, id, new Opts(Map.of(), null, Mode.PUSH, true)); }

    private void launch(Player p, String id, Opts o) {
        if (p == null) return;
        // ConfigManager publishes immutable snapshots, so resolving an id here is safe from any thread.
        DialogConfig cfg = plugin.config().dialog(id);
        if (cfg == null) {
            // Do not increment epoch: WAIT_FOR_RESPONSE must still close when no dialog was actually opened.
            plugin.sched().entity(p, () -> {
                if (p.isOnline()) plugin.config().send(p, "dialog-not-found", "id", id);
            });
            return;
        }

        Session session = sessions.computeIfAbsent(p.getUniqueId(), k -> new Session());
        session.epoch.incrementAndGet(); // invalidate pending wait-for-response actions before scheduling
        plugin.sched().entity(p, () -> {
            if (p.isOnline()) doOpen(p, cfg, o);
        });
    }

    /** Public API entry point: all Player access is deferred to the player's entity scheduler. */
    public void open(Player p, DialogConfig cfg, Opts o) {
        if (p == null) return;
        Session session = sessions.computeIfAbsent(p.getUniqueId(), k -> new Session());
        session.epoch.incrementAndGet(); // invalidate pending wait-for-response actions immediately
        plugin.sched().entity(p, () -> doOpen(p, cfg, o));
    }

    public void back(Player p) {
        Session s = sessions.get(p.getUniqueId());
        DialogConfig prev = plugin.config().dialog(s == null ? null : s.history.pollFirst());
        if (prev == null) close(p); else open(p, prev, new Opts(Map.of(), null, Mode.REPLACE, false));
    }

    public void refresh(Player p) {
        Session s = sessions.get(p.getUniqueId());
        DialogConfig cfg = s == null ? null : plugin.config().dialog(s.current);
        if (cfg != null) open(p, cfg, new Opts(Map.of(), null, Mode.REPLACE, false));
    }

    /** Closes whatever is open (any platform) and forgets the Back history. */
    public void close(Player p) {
        plugin.router().adapterFor(p).closeDialog(p);
        closed(p);
        Session s = sessions.get(p.getUniqueId());
        if (s != null) s.epoch.incrementAndGet();
    }

    private void closed(Player p) {
        Session s = sessions.get(p.getUniqueId());
        if (s != null) { s.current = null; s.history.clear(); }
    }

    /** Player left: drop every per-player state. */
    void cleanup(UUID id) {
        sessions.remove(id);
        settings.remove(id);
        plugin.router().cleanup(id);
    }

    private void doOpen(Player p, DialogConfig cfg, Opts o) {
        if (!p.isOnline()) return;
        ConfigManager c = plugin.config();
        if (!cfg.permission().isBlank() && !p.hasPermission(cfg.permission())) { c.send(p, "no-permission"); Util.sound(p, c.settings(), "error"); return; }
        if (!test(p, cfg.open(), o.prefill())) { deny(p, cfg.open(), cfg, o.prefill(), false, NOOP); return; }
        DialogEvents.Open event = new DialogEvents.Open(p, cfg.id());
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled()) return;

        Session s = sessions.computeIfAbsent(p.getUniqueId(), k -> new Session());
        if (o.mode() == Mode.FRESH) s.history.clear();
        else if (o.mode() == Mode.PUSH && s.current != null && !s.current.equals(cfg.id())) {
            s.history.addFirst(s.current);
            while (s.history.size() > 16) s.history.removeLast();
        }
        s.current = cfg.id();
        if (o.mode() == Mode.FRESH) Util.sound(p, c.settings(), "click");
        try {
            plugin.router().adapterFor(p).openDialog(p, cfg, defaults(p, cfg, o.prefill()), o.error());
        } catch (RuntimeException ex) {
            plugin.getLogger().warning("Could not show dialog '" + cfg.id() + "' to " + p.getName() + ": " + ex);
            if (c.settings().debug()) ex.printStackTrace();
            c.send(p, "dialog-error");
            return;
        }
        if (o.runOnOpen()) run(p, cfg.onOpen(), 0, cfg, o.prefill(), NOOP);
    }

    // ================================================================ submit (every platform ends here)

    /** Call on the player's thread. @param raw values exactly as received from the client (untrusted) */
    public void submit(Player p, DialogConfig cfg, String buttonId, Map<String, String> raw) {
        Button b = cfg.button(buttonId);
        if (!p.isOnline() || b == null) return;
        Session s = sessions.computeIfAbsent(p.getUniqueId(), k -> new Session());
        long now = System.currentTimeMillis();
        if (now - s.lastSubmit < 120) return;    // double-click / packet spam guard
        s.lastSubmit = now;
        Util.sound(p, plugin.config().settings(), "click");

        int epoch = s.epoch.get();
        Runnable done = () -> settle(p, cfg, s, epoch);   // every path below ends here, so a wait screen can never get stuck
        Map<String, String> in = normalize(cfg, raw);
        if (!test(p, b.view(), in)) { deny(p, b.view(), cfg, in, false, done); return; }   // a forged click can target a hidden button
        DialogEvents.Submit event = new DialogEvents.Submit(p, cfg.id(), buttonId, in);
        Bukkit.getPluginManager().callEvent(event);
        if (event.isCancelled()) { done.run(); return; }
        String error = b.validate() ? validate(p, cfg, in) : null;
        if (error != null) { Util.sound(p, plugin.config().settings(), "error"); reopen(p, cfg, in, Util.mm(error)); done.run(); return; }
        if (!test(p, b.click(), in)) { deny(p, b.click(), cfg, in, true, done); return; }
        run(p, b.actions(), 0, cfg, in, done);
    }

    /**
     * after_action: wait_for_response leaves the client on a "waiting" screen until the server shows or closes a dialog.
     * If the click produced neither (no [dialog], [back], [refresh], [close], no error banner), close it ourselves.
     */
    private void settle(Player p, DialogConfig cfg, Session s, int epoch) {
        if (cfg.after() != After.WAIT_FOR_RESPONSE || s.epoch.get() != epoch || !p.isOnline()) return;
        if (plugin.router().route(p) == DialogRouter.Platform.NATIVE) close(p);
    }

    private void deny(Player p, Req r, DialogConfig cfg, Map<String, String> in, boolean reopen, Runnable done) {
        Util.sound(p, plugin.config().settings(), "error");
        if (!r.denyActions().isEmpty()) { run(p, r.denyActions(), 0, cfg, in, done); return; }
        Component reason = comp(p, r.deny().isBlank() ? plugin.config().raw(p, "requirement-failed") : r.deny(), in);
        if (reopen) reopen(p, cfg, in, reason);
        else p.sendMessage(Util.mm(plugin.config().raw(p, "prefix")).append(reason));
        done.run();
    }

    private void reopen(Player p, DialogConfig cfg, Map<String, String> in, Component error) {
        Component banner = Util.mm(plugin.config().raw(p, "error-prefix")).append(error.colorIfAbsent(TextColor.color(0xEF476F)));
        open(p, cfg, new Opts(Map.copyOf(in), banner, Mode.REPLACE, false));
    }

    /**
     * Runs actions in order; [delay] N pauses the rest. A failing step aborts the remainder (e.g. no money).
     * {@code done} runs exactly once when the list ends, aborts or (after delays) finally completes.
     */
    private void run(Player p, List<Act> acts, int from, DialogConfig cfg, Map<String, String> in, Runnable done) {
        for (int i = from; i < acts.size(); i++) {
            Act a = acts.get(i);
            if (a.type().equals("delay")) {
                int next = i + 1;
                plugin.sched().entityDelayed(p, number(a.arg(), 20), () -> run(p, acts, next, cfg, in, done));
                return;
            }
            UnaryOperator<String> filter = switch (a.type()) {
                case "console", "op" -> STRICT;
                case "message", "actionbar", "title" -> Util::esc;
                default -> UnaryOperator.identity();
            };
            try {
                String arg = fmt(p, a.arg(), in, filter);
                if (a.type().equals("dialog")) nextWith(p, arg, in);
                else ACTIONS.get(a.type()).accept(p, arg);
            } catch (Stop stop) {
                if (stop.key != null) plugin.config().send(p, stop.key);
                break;
            } catch (RuntimeException ex) {
                plugin.getLogger().warning("Action [" + a.type() + "] " + a.arg() + " in dialog '" + cfg.id() + "' failed: " + ex);
                break;
            }
        }
        done.run();
    }

    /** "[dialog] id" opens the next step; "[dialog] id keep" also carries over every value typed so far (multi-step wizard). */
    private void nextWith(Player p, String arg, Map<String, String> typed) {
        String[] x = arg.strip().split("\\s+", 2);
        if (x[0].isEmpty()) throw STOP;
        boolean keep = x.length > 1 && x[1].strip().equalsIgnoreCase("keep");
        launch(p, x[0], new Opts(keep ? Map.copyOf(typed) : Map.of(), null, Mode.PUSH, true));
    }
}
