package com.legendarydialog;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Sandboxed expression engine (no JavaScript): numbers, strings, + - * / %, comparisons, && || !, parentheses.
 * Bare words resolve through {@code vars} (money, world...) and otherwise are strings, so
 * {@code world == world_nether} and {@code world == "world_nether"} both work. Invalid input throws.
 */
final class Expr {

    private static final Pattern TOKEN = Pattern.compile(
            "\"([^\"]*)\"|'([^']*)'|(&&|\\|\\||==|!=|>=|<=|[()+\\-*/%<>!])|([^\\s()+*/%<>!=&|\"']+)");
    private static final Pattern MONEY = Pattern.compile("(\\d+(?:\\.\\d+)?)([kmbt]?)");
    private static final String[] CMP = {">=", "<=", "==", "!=", ">", "<"};

    private static final int MAX_DEPTH = 256, MAX_TOKENS = 512;   // hostile / accidental input must never overflow the stack

    private final List<String> tokens = new ArrayList<>();
    private final Function<String, Object> vars;
    private int pos, depth;

    private Expr(String s, Function<String, Object> vars) {
        this.vars = vars;
        Matcher m = TOKEN.matcher(s);
        for (int i = 0; i < s.length(); ) {
            if (Character.isWhitespace(s.charAt(i))) { i++; continue; }
            if (!m.region(i, s.length()).lookingAt()) throw new IllegalArgumentException("unexpected '" + s.charAt(i) + "'");
            String str = m.group(1) != null ? m.group(1) : m.group(2);
            tokens.add(str != null ? "\u0001" + str : m.group());   // \u0001 marks a string literal
            if (tokens.size() > MAX_TOKENS) throw new IllegalArgumentException("expression too long");
            i = m.end();
        }
    }

    static boolean test(String expression, Function<String, Object> vars) {
        Expr e = new Expr(expression, vars);
        Object v = e.or();
        if (e.pos < e.tokens.size()) throw new IllegalArgumentException("unexpected '" + e.tokens.get(e.pos) + "'");
        return truthy(v);
    }

    /** "50k" -> 50000, "$1,000" -> 1000, "2.5m" -> 2500000; null if not a plain positive amount. */
    static Double money(String raw) {
        Matcher m = MONEY.matcher(raw.toLowerCase().replaceAll("[$,_]", "").strip());
        if (!m.matches()) return null;
        double mult = switch (m.group(2)) { case "k" -> 1e3; case "m" -> 1e6; case "b" -> 1e9; case "t" -> 1e12; default -> 1; };
        double v = Double.parseDouble(m.group(1)) * mult;
        return Double.isFinite(v) ? v : null;
    }

    private boolean eat(String s) {
        if (pos < tokens.size() && tokens.get(pos).equals(s)) { pos++; return true; }
        return false;
    }

    private void enter() {
        if (++depth > MAX_DEPTH) throw new IllegalArgumentException("expression nested too deeply");
    }

    private Object or() {
        enter();
        try {
            Object l = and();
            while (eat("||")) { Object r = and(); l = truthy(l) || truthy(r); }
            return l;
        } finally { depth--; }
    }

    private Object and() {
        Object l = not();
        while (eat("&&")) { Object r = not(); l = truthy(l) && truthy(r); }
        return l;
    }

    private Object not() {
        enter();
        try {
            return eat("!") ? (Object) !truthy(not()) : cmp();
        } finally { depth--; }
    }

    private Object cmp() {
        Object l = add();
        for (String op : CMP) if (eat(op)) return compare(op, l, add());
        return l;
    }

    private Object add() {
        Object l = mul();
        while (true) {
            if (eat("+")) {
                Object r = mul();
                l = l instanceof Double a && r instanceof Double b ? (Object) (a + b) : str(l) + str(r);
            } else if (eat("-")) l = num(l) - num(mul());
            else return l;
        }
    }

    private Object mul() {
        Object l = unary();
        while (true) {
            boolean times = eat("*"), div = !times && eat("/"), mod = !times && !div && eat("%");
            if (!times && !div && !mod) return l;
            double a = num(l), b = num(unary());
            l = times ? a * b : b == 0 ? 0d : div ? a / b : a % b;
        }
    }

    private Object unary() {
        enter();
        try {
            return eat("-") ? (Object) (-num(unary())) : primary();
        } finally { depth--; }
    }

    private Object primary() {
        if (pos >= tokens.size()) throw new IllegalArgumentException("unexpected end");
        String t = tokens.get(pos++);
        if (t.equals("(")) {
            Object v = or();
            if (!eat(")")) throw new IllegalArgumentException("missing ')'");
            return v;
        }
        if (t.startsWith("\u0001")) return t.substring(1);
        if (t.equalsIgnoreCase("true") || t.equalsIgnoreCase("false")) return Boolean.parseBoolean(t);
        Double d = asDouble(t);
        if (d != null) return d;
        Object v = vars.apply(t.toLowerCase());
        return v instanceof Number n ? (Object) n.doubleValue() : v != null ? v : t;
    }

    private static Object compare(String op, Object a, Object b) {
        Double x = asDouble(a), y = asDouble(b);
        if (x != null && y != null) {
            return switch (op) { case "==" -> x.equals(y); case "!=" -> !x.equals(y); case ">=" -> x >= y; case "<=" -> x <= y; case ">" -> x > y; default -> x < y; };
        }
        boolean eq = str(a).equalsIgnoreCase(str(b));
        return op.equals("==") ? eq : op.equals("!=") ? !eq : false;   // ordering non-numbers fails closed
    }

    private static boolean truthy(Object v) {
        return v instanceof Boolean b ? b : v instanceof Double d ? d != 0 : v != null && v.toString().equalsIgnoreCase("true");
    }

    private static double num(Object v) {
        Double d = asDouble(v);
        if (d == null) throw new IllegalArgumentException("'" + v + "' is not a number");
        return d;
    }

    private static String str(Object v) {
        return v instanceof Double d && d == Math.rint(d) && Math.abs(d) < 1e15 ? String.valueOf(d.longValue()) : String.valueOf(v);
    }

    private static Double asDouble(Object v) {
        if (v instanceof Double d) return d;
        if (!(v instanceof String s)) return null;
        try { return Double.parseDouble(s.replace(",", "")); } catch (NumberFormatException e) { return null; }
    }
}
