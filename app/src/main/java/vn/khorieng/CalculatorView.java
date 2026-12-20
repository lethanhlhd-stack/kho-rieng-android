package vn.khorieng;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

final class CalculatorView extends LinearLayout {
    interface Unlock {
        boolean tryCode(String code);
        void setup();
    }

    private static final int BACK = Color.rgb(12, 27, 37);
    private static final int NUMBER = Color.rgb(29, 48, 63);
    private static final int OPERATOR = Color.rgb(41, 65, 79);
    private static final int ACCENT = Color.rgb(137, 229, 203);
    private final Unlock unlock;
    private final TextView display;
    private final List<String> expression = new ArrayList<>();
    private String current = "";
    private boolean result;

    CalculatorView(Context context, Unlock unlock) {
        super(context);
        this.unlock = unlock;
        setOrientation(VERTICAL);
        setBackgroundColor(BACK);
        setPadding(dp(12), dp(10), dp(12), dp(12));
        LinearLayout header = new LinearLayout(context);
        header.setOrientation(VERTICAL);
        header.setGravity(Gravity.BOTTOM);
        header.setPadding(dp(15), 0, dp(15), dp(18));
        header.setBackground(shape(Color.rgb(17, 36, 49), 24));
        TextView heading = text("Máy tính", 16, Color.rgb(178, 207, 217));
        header.addView(heading);
        display = text("0", 42, Color.WHITE);
        display.setMaxLines(2);
        display.setGravity(Gravity.END);
        display.setPadding(0, dp(12), 0, 0);
        header.addView(display, new LayoutParams(-1, -2));
        header.setOnLongClickListener(v -> {
            unlock.setup();
            return true;
        });
        addView(header, new LayoutParams(-1, 0, 2.5f));
        String[][] keys = {
            {"AC", "DEL", "%", "÷"},
            {"7", "8", "9", "×"},
            {"4", "5", "6", "−"},
            {"1", "2", "3", "+"},
            {"±", "0", ".", "="}
        };
        for (String[] labels : keys) {
            LinearLayout row = new LinearLayout(context);
            for (String key : labels) {
                boolean equal = "=".equals(key);
                boolean digit = key.length() == 1 && "0123456789.".contains(key);
                TextView button = text(key, key.length() > 1 ? 18 : 27, equal ? BACK : Color.WHITE);
                button.setGravity(Gravity.CENTER);
                button.setBackground(shape(equal ? ACCENT : digit ? NUMBER : OPERATOR, 16));
                button.setOnClickListener(view -> press(key));
                LayoutParams cell = new LayoutParams(0, -1, 1);
                cell.setMargins(dp(4), dp(5), dp(4), dp(3));
                row.addView(button, cell);
            }
            addView(row, new LayoutParams(-1, 0, 1));
        }
    }

    private void press(String key) {
        switch (key) {
            case "AC":
                expression.clear();
                current = "";
                result = false;
                break;
            case "DEL":
                result = false;
                if (!current.isEmpty()) current = current.substring(0, current.length() - 1);
                else if (!expression.isEmpty()) {
                    expression.remove(expression.size() - 1);
                    current = expression.remove(expression.size() - 1);
                }
                break;
            case "±":
                if (current.startsWith("-")) current = current.substring(1);
                else if (!current.isEmpty() && !"0".equals(current)) current = "-" + current;
                break;
            case "%":
                if (!current.isEmpty()) {
                    current = new BigDecimal(current).movePointLeft(2).stripTrailingZeros().toPlainString();
                }
                break;
            case "+":
            case "−":
            case "×":
            case "÷":
                if (!current.isEmpty()) {
                    expression.add(current);
                    expression.add(key);
                    current = "";
                } else if (!expression.isEmpty()) {
                    expression.set(expression.size() - 1, key);
                }
                result = false;
                break;
            case "=":
                if (!result && expression.isEmpty() && current.matches("[0-9]{6,12}") && unlock.tryCode(current)) {
                    return;
                }
                if (current.isEmpty() || expression.isEmpty()) {
                    result = true;
                    break;
                }
                try {
                    current = CalculatorMath.evaluate(expression, current).stripTrailingZeros().toPlainString();
                } catch (ArithmeticException error) {
                    current = "";
                    display.setText("Lỗi");
                    expression.clear();
                    result = true;
                    return;
                }
                expression.clear();
                result = true;
                break;
            default:
                if (result) {
                    current = "";
                    expression.clear();
                    result = false;
                }
                if (current.length() >= 22) return;
                if (".".equals(key)) {
                    if (current.contains(".")) return;
                    if (current.isEmpty()) current = "0";
                }
                current += key;
        }
        String value = String.join(" ", expression);
        display.setText(value.isEmpty() ? current.isEmpty() ? "0" : current : value + " " + current);
    }

    private TextView text(String text, int size, int color) {
        TextView view = new TextView(getContext());
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        return shape;
    }

    private int dp(int n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }
}