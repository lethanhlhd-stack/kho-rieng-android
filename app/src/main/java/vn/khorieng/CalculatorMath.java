package vn.khorieng;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.List;

final class CalculatorMath {
    private CalculatorMath() {}
    static BigDecimal evaluate(List<String> expression, String last) {
        BigDecimal sum = BigDecimal.ZERO;
        BigDecimal part = new BigDecimal(expression.get(0));
        for (int i = 1; i < expression.size(); i += 2) {
            BigDecimal right = new BigDecimal(i + 1 == expression.size() ? last : expression.get(i + 1));
            switch (expression.get(i)) {
                case "×": part = part.multiply(right, MathContext.DECIMAL64); break;
                case "÷": part = part.divide(right, MathContext.DECIMAL64); break;
                case "+": sum = sum.add(part); part = right; break;
                case "−": sum = sum.add(part); part = right.negate(); break;
                default: throw new IllegalArgumentException("Unsupported operator");
            }
        }
        return sum.add(part);
    }

}