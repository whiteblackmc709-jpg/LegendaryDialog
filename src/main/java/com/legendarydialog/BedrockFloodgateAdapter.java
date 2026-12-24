package com.legendarydialog;

import com.legendarydialog.DialogConfig.*;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.SimpleForm;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Dialog -> Floodgate Cumulus form. No inputs: SimpleForm. With inputs: CustomForm plus an "action" dropdown
 * (Bedrock custom forms have a single Submit button). Callbacks arrive on a network thread, so results hop to the
 * player's own thread before touching Bukkit. Only instantiated when Floodgate is installed.
 */
final class BedrockFloodgateAdapter implements DialogAdapter {

    private final LegendaryDialogPlugin plugin;

    BedrockFloodgateAdapter(LegendaryDialogPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public void openDialog(Player p, DialogConfig cfg, Map<String, String> values, Component error) {
        List<Button> buttons = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (Button b : cfg.buttons()) {
            boolean ok = plugin.manager().test(p, b.view(), values);
            if (ok || b.view().lock()) { buttons.add(b); labels.add(txt(p, b.label(), values) + (ok ? "" : " §8[🔒]")); }
        }
        if (cfg.exit() != null) { buttons.add(cfg.exit()); labels.add(txt(p, cfg.exit().label(), values)); }

        StringBuilder head = new StringBuilder(error == null ? "" : "§c" + Util.legacy(error) + "\n\n");
        int bodyStart = head.length();
        for (Part part : cfg.body()) {
            String text = part instanceof Msg m ? m.text() : part instanceof Item i ? i.desc() : "";
            if (!text.isBlank()) head.append(head.length() > bodyStart ? "\n\n" : "").append(txt(p, text, values));
        }
        String title = txt(p, cfg.title(), values);
        boolean sent = cfg.inputs().isEmpty() ? simple(p, cfg, buttons, labels, title, head.toString()) : custom(p, cfg, values, buttons, labels, title, head.toString());
        if (!sent) plugin.config().send(p, "bedrock-send-failed");
    }

    private boolean simple(Player p, DialogConfig cfg, List<Button> buttons, List<String> labels, String title, String content) {
        SimpleForm.Builder form = SimpleForm.builder().title(title).content(content);
        if (buttons.isEmpty()) form.button("OK");
        labels.forEach(form::button);
        form.validResultHandler(r -> {
            int i = r.clickedButtonId();
            if (i >= 0 && i < buttons.size()) submit(p, cfg, buttons.get(i), Map.of());
        });
        return plugin.hooks().sendForm(p.getUniqueId(), form.build());
    }

    private boolean custom(Player p, DialogConfig cfg, Map<String, String> values, List<Button> buttons, List<String> labels, String title, String content) {
        CustomForm.Builder form = CustomForm.builder().title(title);
        int index = 0;
        if (!content.isBlank()) { form.label(content); index++; }
        Map<String, Integer> at = new HashMap<>();   // input key -> component index (labels count as components)
        for (Input in : cfg.inputs()) {
            String label = txt(p, in.label(), values), v = values.get(in.key());
            if (in instanceof Text t) form.input(label, t.hint(), v);
            else if (in instanceof Slider s) form.slider(label, s.min(), s.max(), s.step(), Math.max(s.min(), Math.min(s.max(), parse(v, s.initial()))));
            else if (in instanceof Toggle) form.toggle(label, Boolean.parseBoolean(v));
            else {
                Drop d = (Drop) in;
                int selected = 0;
                List<String> options = new ArrayList<>();
                for (int i = 0; i < d.options().size(); i++) {
                    options.add(txt(p, d.options().get(i).display(), values));
                    if (d.options().get(i).id().equals(v)) selected = i;
                }
                form.dropdown(label, options, selected);
            }
            at.put(in.key(), index++);
        }
        int actionAt = buttons.size() > 1 ? index : -1;
        if (actionAt >= 0) form.dropdown("§lAction", labels, 0);
        form.validResultHandler(r -> {
            Map<String, String> raw = new HashMap<>();
            for (Input in : cfg.inputs()) {
                int i = at.get(in.key());
                try {
                    if (in instanceof Text) raw.put(in.key(), r.asInput(i) == null ? "" : r.asInput(i));
                    else if (in instanceof Slider) { float f = r.asSlider(i); raw.put(in.key(), f == Math.rint(f) ? String.valueOf((long) f) : String.valueOf(f)); }
                    else if (in instanceof Toggle) raw.put(in.key(), String.valueOf(r.asToggle(i)));
                    else { Drop d = (Drop) in; int sel = r.asDropdown(i); if (sel >= 0 && sel < d.options().size()) raw.put(in.key(), d.options().get(sel).id()); }
                } catch (RuntimeException ex) {
                    plugin.getLogger().fine("Bedrock form field '" + in.key() + "' unreadable: " + ex);
                }
            }
            int chosen = 0;
            try { chosen = actionAt < 0 ? 0 : r.asDropdown(actionAt); } catch (RuntimeException ex) { chosen = -1; }
            if (chosen >= 0 && chosen < buttons.size()) submit(p, cfg, buttons.get(chosen), raw);
        });
        return plugin.hooks().sendForm(p.getUniqueId(), form.build());
    }

    private void submit(Player p, DialogConfig cfg, Button b, Map<String, String> raw) {
        plugin.sched().entity(p, () -> plugin.manager().submit(p, cfg, b.id(), raw));
    }

    private String txt(Player p, String raw, Map<String, String> values) {
        return Util.legacy(plugin.manager().comp(p, raw, values));
    }

    private static float parse(String s, float def) {
        try { return Float.parseFloat(s); } catch (NumberFormatException | NullPointerException e) { return def; }
    }
}
