// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.input.calculator;

import java.math.BigDecimal;
import java.math.MathContext;

/** Local four-operation calculator. Decimal arithmetic; division has 16 significant digits. */
public final class CalculatorState {
    private static final int MAX_INPUT = 128;
    private String expression = "0";
    private String result;
    private String error = "";

    public String getExpression() { return expression; }
    public String getResult() { return result; }
    public String getError() { return error; }
    public void clear() { expression = "0"; result = null; error = ""; }

    private static boolean operator(char c) { return c == '+' || c == '-' || c == '*' || c == '/'; }
    private int operandStart() {
        int i = expression.length();
        while (i > 0 && (Character.isDigit(expression.charAt(i - 1)) || expression.charAt(i - 1) == '.')) i--;
        return i;
    }
    private void edit(String next) {
        result = null; error = "";
        if (next.length() <= MAX_INPUT) { expression = next; calculate(); }
        else error = "算式太长，请分步计算";
    }
    public void press(String key) {
        if ("C".equals(key)) { clear(); return; }
        if ("⌫".equals(key)) {
            edit(expression.length() <= 1 ? "0" : expression.substring(0, expression.length() - 1));
            if (expression.equals("-")) expression = "0";
            return;
        }
        if (key.length() != 1) throw new IllegalArgumentException("Unknown calculator key");
        char c = key.charAt(0);
        if (c == '×') c = '*'; else if (c == '÷') c = '/'; else if (c == '−') c = '-';
        if (c >= '0' && c <= '9' || c == '.') {
            int start = operandStart();
            String operand = expression.substring(start);
            if (c == '.' && operand.contains(".")) return;
            String next;
            if (c == '.') next = expression + (operand.isEmpty() ? "0." : ".");
            else next = (operand.equals("0") ? expression.substring(0, start) : expression) + c;
            edit(next); return;
        }
        if (operator(c)) {
            int end = expression.length();
            while (end > 0 && operator(expression.charAt(end - 1))) end--;
            edit((end == 0 ? "0" : expression.substring(0, end)) + c); return;
        }
        throw new IllegalArgumentException("Unknown calculator key");
    }
    private void calculate() {
        if (operator(expression.charAt(expression.length() - 1))) return;
        try {
            BigDecimal value = new Parser(expression).expression();
            result = value.signum() == 0 ? "0" : value.stripTrailingZeros().toPlainString();
            error = "";
        } catch (ArithmeticException ex) {
            result = null; error = "不能除以零";
        } catch (IllegalArgumentException ex) {
            result = null; error = "算式不完整，请继续输入";
        }
    }
    private static final class Parser {
        private final String text;
        private int at;
        Parser(String text) { this.text = text; }
        BigDecimal expression() {
            BigDecimal value = term();
            while (at < text.length()) {
                char op = text.charAt(at++);
                if (op != '+' && op != '-') throw new IllegalArgumentException("Invalid operator");
                BigDecimal right = term();
                value = op == '+' ? value.add(right) : value.subtract(right);
            }
            return value;
        }
        private BigDecimal term() {
            BigDecimal value = number();
            while (at < text.length() && (text.charAt(at) == '*' || text.charAt(at) == '/')) {
                char op = text.charAt(at++); BigDecimal right = number();
                value = op == '*' ? value.multiply(right) : value.divide(right, MathContext.DECIMAL64);
            }
            return value;
        }
        private BigDecimal number() {
            int start = at;
            if (at < text.length() && (text.charAt(at) == '+' || text.charAt(at) == '-')) at++;
            int digits = 0;
            while (at < text.length() && (Character.isDigit(text.charAt(at)) || text.charAt(at) == '.')) {
                if (Character.isDigit(text.charAt(at))) digits++;
                at++;
            }
            if (digits == 0) throw new IllegalArgumentException("Missing number");
            return new BigDecimal(text.substring(start, at));
        }
    }
}
