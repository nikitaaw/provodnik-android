package app.files.ui;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.TypedValue;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Мелкие помощники для программного UI. */
public final class Ui {

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    public static GradientDrawable round(int color, Context c, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    public static GradientDrawable round(int color, int strokeColor, Context c, float radiusDp) {
        GradientDrawable d = round(color, c, radiusDp);
        d.setStroke(dp(c, 1), strokeColor);
        return d;
    }

    /** Фон с ripple-эффектом. */
    public static RippleDrawable ripple(int color, Context c, float radiusDp, int rippleColor) {
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), round(color, c, radiusDp), null);
    }

    public static TextView text(Context c, String s, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        return t;
    }

    public static TextView bold(Context c, String s, float sp, int color) {
        TextView t = text(c, s, sp, color);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    public static void pad(View v, Context c, float l, float t, float r, float b) {
        v.setPadding(dp(c, l), dp(c, t), dp(c, r), dp(c, b));
    }

    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(android.view.Gravity.CENTER_VERTICAL);
        return l;
    }

    public static LinearLayout col(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout.LayoutParams lp(int w, int h) {
        return new LinearLayout.LayoutParams(w, h);
    }

    public static final class Palette {
        public final int bg, surface, fg, muted, border, accent, accentSoft, red, green, yellow;
        public final boolean dark;

        private Palette(boolean dark) {
            this.dark = dark;
            if (dark) {
                bg = Color.parseColor("#0F1115");
                surface = Color.parseColor("#171A21");
                fg = Color.parseColor("#E8EAF0");
                muted = Color.parseColor("#98A0B3");
                border = Color.parseColor("#262B36");
                accent = Color.parseColor("#8AA6FF");
                accentSoft = Color.parseColor("#22B3C4FF");
                red = Color.parseColor("#FF6B6B");
                green = Color.parseColor("#6FD08C");
                yellow = Color.parseColor("#E8C46B");
            } else {
                bg = Color.parseColor("#F4F5F8");
                surface = Color.parseColor("#FFFFFF");
                fg = Color.parseColor("#14161C");
                muted = Color.parseColor("#6A7285");
                border = Color.parseColor("#DDE1EA");
                accent = Color.parseColor("#3B62E8");
                accentSoft = Color.parseColor("#1A3B62E8");
                red = Color.parseColor("#C93A3A");
                green = Color.parseColor("#1E8A4C");
                yellow = Color.parseColor("#9A6B10");
            }
        }

        public static Palette of(Context c) {
            boolean dark = (c.getResources().getConfiguration().uiMode
                    & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
            return new Palette(dark);
        }
    }

    private Ui() {}
}
