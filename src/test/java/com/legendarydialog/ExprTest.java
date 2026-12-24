package com.legendarydialog;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExprTest {

    @Test
    void evaluatesArithmeticWithExpectedPrecedence() {
        assertTrue(Expr.test("(4 + 3 * 2) == 10", key -> null));
        assertTrue(Expr.test("20 / 2 + 3 == 13", key -> null));
        assertFalse(Expr.test("20 / 2 + 3 < 13", key -> null));
    }

    @Test
    void resolvesVariablesAndBooleanOperators() {
        Map<String, Object> values = Map.of(
                "money", 6000d,
                "world", "world",
                "level", 25d,
                "enabled", false
        );

        assertTrue(Expr.test(
                "money >= 5000 && (world == world_nether || level >= 20)",
                values::get
        ));
        assertTrue(Expr.test(
                "!enabled && (level >= 10 || world == \"world_nether\")",
                values::get
        ));
        assertFalse(Expr.test("money < 1000 || enabled", values::get));
    }

    @Test
    void parsesSupportedMoneySuffixesAndRejectsInvalidAmounts() {
        assertEquals(1_000d, Expr.money("$1,000"));
        assertEquals(50_000d, Expr.money("50k"));
        assertEquals(2_500_000d, Expr.money("2.5m"));
        assertEquals(3_000_000_000d, Expr.money("3b"));
        assertEquals(1_000_000_000_000d, Expr.money("1t"));
        org.junit.jupiter.api.Assertions.assertNull(Expr.money("-5"));
        org.junit.jupiter.api.Assertions.assertNull(Expr.money("12coins"));
    }

    @Test
    void rejectsMalformedExpressions() {
        assertThrows(IllegalArgumentException.class, () -> Expr.test("money >=", key -> 100d));
        assertThrows(IllegalArgumentException.class, () -> Expr.test("(true", key -> null));
        assertThrows(IllegalArgumentException.class, () -> Expr.test("", key -> null));
    }

    @Test
    void enforcesTokenAndNestingLimits() {
        String tooManyTokens = String.join(" || ", java.util.Collections.nCopies(260, "true"));
        String tooDeep = "(".repeat(260) + "true" + ")".repeat(260);

        assertThrows(IllegalArgumentException.class, () -> Expr.test(tooManyTokens, key -> null));
        assertThrows(IllegalArgumentException.class, () -> Expr.test(tooDeep, key -> null));
    }
}
