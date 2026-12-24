package com.legendarydialog;

import java.nio.file.Path;
import java.util.List;
import java.util.regex.Pattern;

/** One dialog file, fully parsed. Everything a dialog can contain lives in this file. */
public record DialogConfig(String id, Path file, String title, String externalTitle, Type type, int columns,
                           int buttonWidth, boolean escape, boolean pause, After after, List<Part> body,
                           List<Part> staticBody, List<Input> inputs, List<Button> buttons, Button exit, Req open,
                           List<Act> onOpen, List<String> commands, String permission, boolean quick,
                           boolean pauseMenu, int rows, boolean registry, List<String> dialogs) {

    public static final String EXIT = "_exit";

    /** DIALOG_LIST = hub of other dialogs (native DialogListType), SERVER_LINKS = vanilla server-links screen. */
    public enum Type { NOTICE, CONFIRMATION, MULTI_ACTION, DIALOG_LIST, SERVER_LINKS }
    public enum After { CLOSE, NONE, WAIT_FOR_RESPONSE }
    public enum Kind { NONE, INTEGER, DOUBLE, MONEY, PLAYER, REGEX }

    public sealed interface Part permits Msg, Item, Input, Button { }
    public sealed interface Input extends Part permits Text, Slider, Toggle, Drop {
        String key();
        String label();
    }

    public record Msg(String text, int width) implements Part { }
    public record Item(String material, Integer cmd, String skull, String texture, String desc, int width, int height,
                       boolean decorations, boolean tooltip) implements Part { }
    public record Text(String key, String label, int width, boolean labelVisible, String initial, int max,
                       boolean multiline, int maxLines, int height, String hint, Check check) implements Input { }
    public record Slider(String key, String label, int width, float min, float max, float initial, float step,
                         String format) implements Input { }
    public record Toggle(String key, String label, String initial, String onTrue, String onFalse) implements Input { }
    public record Drop(String key, String label, int width, List<Opt> options, String initial) implements Input { }
    public record Opt(String id, String display) { }
    public record Button(String id, String label, String tooltip, int width, String icon, Integer cmd, int slot,
                         String url, String copy, Req view, Req click, List<Act> actions, boolean validate,
                         String model, String command) implements Part { }

    /** "[type] argument" */
    public record Act(String type, String arg) {
        public static Act parse(String raw) {
            String s = raw == null ? "" : raw.strip();
            int end = s.indexOf(']');
            if (!s.startsWith("[") || end < 2) return null;
            String type = s.substring(1, end).strip().toLowerCase();
            return DialogManager.ACTIONS.containsKey(type) ? new Act(type, s.substring(end + 1).strip()) : null;
        }
    }

    /** All checks must pass. A check is "permission: x", "!permission: x", "group: x" or an expression. */
    public record Req(List<String> checks, boolean lock, String deny, List<Act> denyActions) {
        public static final Req NONE = new Req(List.of(), false, "", List.of());

        public static Req of(String expression) {
            return new Req(List.of(expression), false, "", List.of());
        }
    }

    public record Check(Kind kind, Pattern regex, double min, double max, boolean hasMin, boolean hasMax,
                        boolean required, boolean notSelf, String error) {
        public static final Check NONE = new Check(Kind.NONE, null, 0, 0, false, false, false, false, "");
    }

    /** True when this dialog has to exist in the server's dialog registry (G key, ESC menu or an explicit flag). */
    public boolean registered() { return quick || pauseMenu || registry; }

    /** Same dialog with another button list (used to give a hub its generated buttons). */
    public DialogConfig withButtons(List<Button> newButtons) {
        return new DialogConfig(id, file, title, externalTitle, type, columns, buttonWidth, escape, pause, after, body,
                staticBody, inputs, List.copyOf(newButtons), exit, open, onOpen, commands, permission, quick, pauseMenu,
                rows, registry, dialogs);
    }

    public Button button(String buttonId) {
        if (EXIT.equals(buttonId)) return exit;
        for (Button b : buttons) if (b.id().equals(buttonId)) return b;
        return null;
    }
}
