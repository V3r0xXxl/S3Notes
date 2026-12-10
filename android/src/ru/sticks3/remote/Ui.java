package ru.sticks3.remote;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class Ui {
    public static final int BG = 0xFF0B0F14;
    public static final int CARD = 0xFF12212F;
    public static final int STROKE = 0xFF1D3A55;
    public static final int ACCENT = 0xFF2AD4FF;
    public static final int TEXT = 0xFFE8F1F8;
    public static final int DIM = 0xFF7F96AA;
    public static final int DANGER = 0xFFFF8B96;

    private Ui() {}

    public static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    public static GradientDrawable bg(int fill, int stroke, int radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(c, radiusDp));
        if (stroke != 0) d.setStroke(dp(c, 1), stroke);
        return d;
    }

    public static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        return t;
    }

    public static Button button(Context c, String s, int fg, int fill, int stroke) {
        Button b = new Button(c);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTextColor(fg);
        b.setBackground(bg(fill, stroke, 12, c));
        b.setPadding(dp(c, 6), dp(c, 2), dp(c, 6), dp(c, 2));
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setStateListAnimator(null);
        return b;
    }

    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static LinearLayout.LayoutParams lp(int w, int h, float weight) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.weight = weight;
        return p;
    }

    public static LinearLayout.LayoutParams margin(Context c, int w, int h, int l, int t, int r, int b) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(w, h);
        p.setMargins(dp(c, l), dp(c, t), dp(c, r), dp(c, b));
        return p;
    }

    public static LinearLayout header(Context c, String title, String right, View.OnClickListener onRight) {
        LinearLayout h = row(c);
        h.setBackgroundColor(0xFF0E1A26);
        h.setPadding(dp(c, 14), dp(c, 10), dp(c, 10), dp(c, 10));
        TextView t = text(c, title, 19, TEXT, true);
        h.addView(t, lp(0, -2, 1));
        if (right != null) {
            Button b = button(c, right, ACCENT, 0x00000000, 0);
            b.setOnClickListener(onRight);
            h.addView(b, new LinearLayout.LayoutParams(-2, -2));
        }
        return h;
    }

    public static final int OK = 0xFF35D07F;

    public static void click(View v, final Runnable r) {
        v.setOnClickListener(new View.OnClickListener() { public void onClick(View x) { r.run(); } });
    }

    public static void toast(Context c, String s) { android.widget.Toast.makeText(c, s, android.widget.Toast.LENGTH_SHORT).show(); }

    public static String err(Exception e) {
        String m = e.getMessage();
        return (m == null || m.length() == 0) ? e.getClass().getSimpleName() : m;
    }

    /** Шапка с кнопкой «назад». Возвращает строку-контейнер, куда можно добавить кнопки справа. */
    public static LinearLayout backBar(final android.app.Activity a, String title) {
        a.getWindow().setStatusBarColor(0xFF0E1A26);
        a.getWindow().setNavigationBarColor(0xFF0E1A26);
        LinearLayout head = row(a);
        head.setBackgroundColor(0xFF0E1A26);
        head.setPadding(dp(a, 6), dp(a, 10), dp(a, 8), dp(a, 10));
        Button back = button(a, "‹", ACCENT, 0x00000000, 0);
        back.setTextSize(26);
        click(back, new Runnable() { public void run() { a.finish(); } });
        head.addView(back, new LinearLayout.LayoutParams(dp(a, 40), dp(a, 40)));
        head.addView(text(a, title, 19, TEXT, true), lp(0, -2, 1));
        return head;
    }

    /** Ряд переключателей-«чипсов»: выбранный подсвечен. */
    public static abstract class Chips {
        private final Button[] btns;
        public Chips(Context c, LinearLayout parent, String[] labels, int selected) {
            LinearLayout row = row(c);
            btns = new Button[labels.length];
            for (int i = 0; i < labels.length; i++) {
                final int idx = i;
                Button b = button(c, labels[i], TEXT, CARD, STROKE);
                b.setTextSize(13);
                click(b, new Runnable() { public void run() { select(idx); pick(idx); } });
                btns[i] = b;
                row.addView(b, lpm(c, i));
            }
            parent.addView(row, margin(c, -1, -2, 0, 4, 0, 8));
            select(selected);
        }
        private static LinearLayout.LayoutParams lpm(Context c, int i) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(c, 42), 1);
            p.leftMargin = i == 0 ? 0 : dp(c, 6);
            return p;
        }
        public void select(int idx) {
            for (int i = 0; i < btns.length; i++) {
                boolean on = i == idx;
                btns[i].setTextColor(on ? 0xFF00151F : TEXT);
                btns[i].setBackground(bg(on ? ACCENT : CARD, on ? ACCENT : STROKE, 12, btns[i].getContext()));
            }
        }
        public abstract void pick(int idx);
    }
}
