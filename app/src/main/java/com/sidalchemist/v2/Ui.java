package com.sidalchemist.v2;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.TextView;

/** The look: a beige breadbin case, brown keys and a blue screen, after the Commodore 64. */
final class Ui {
    static final int CASE = 0xFFC9BEA6, CASE_LIGHT = 0xFFDDD3BC, BEZEL = 0xFF2B2723, INK = 0xFF2A241F,
            SCREEN = 0xFF40318D, SCREEN_DEEP = 0xFF33277A, SCREEN_TEXT = 0xFFC3BAFF, SCREEN_DIM = 0xFF8F83DC,
            LEGEND = 0xFFF4EEDF, LED_ON = 0xFFFF4B3E, LED_OFF = 0xFF5A2A26;
    static final int[] STRIPES = {0xFFD9463B, 0xFFE8862F, 0xFFF0C93E, 0xFF5BAA4A, 0xFF3F8FD0};

    private static Typeface pixel;

    static Typeface font(Context c) {
        if (pixel == null) pixel = Typeface.createFromAsset(c.getAssets(), "vt323.ttf");
        return pixel;
    }

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    /** Text as it appears on the C64 screen. */
    static TextView screenText(Context c, String s, int size) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTypeface(font(c));
        t.setTextSize(size);
        t.setTextColor(SCREEN_TEXT);
        return t;
    }

    static GradientDrawable box(Context c, int fill, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(c, radius));
        return d;
    }

    /** One face of a key: the side of the keycap, with its top raised above it. */
    private static Drawable cap(Context c, int side, int top, boolean down) {
        LayerDrawable d = new LayerDrawable(new Drawable[]{box(c, side, 7), box(c, top, 6)});
        int edge = dp(c, 2);
        d.setLayerInset(1, edge, down ? dp(c, 4) : edge, edge, down ? edge : dp(c, 5));
        return d;
    }

    private static Drawable keyShape(Context c, int side, int top) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_pressed}, cap(c, side, top, true));
        s.addState(new int[]{android.R.attr.state_selected}, cap(c, side, top, true));
        s.addState(new int[]{}, cap(c, side, top, false));
        return s;
    }

    private static Button plain(Context c, String label, View.OnClickListener click) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(click);
        b.setStateListAnimator(null);
        b.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        b.setTextSize(15);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setGravity(Gravity.CENTER);
        return b;
    }

    private static Button styled(Button b, Drawable background, int legend) {
        b.setBackground(background);
        b.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled}, {}},
                new int[]{(legend & 0x00FFFFFF) | 0x66000000, legend}));
        int side = dp(b.getContext(), 8);
        b.setPadding(side, 0, side, dp(b.getContext(), 2));
        return b;
    }

    /** A dark typewriter key. */
    static Button key(Context c, String label, View.OnClickListener click) {
        return styled(plain(c, label, click), keyShape(c, 0xFF2E2620, 0xFF4E4239), LEGEND);
    }

    /** A grey function key. */
    static Button functionKey(Context c, String label, View.OnClickListener click) {
        return styled(plain(c, label, click), keyShape(c, 0xFF6C6962, 0xFFA9A59B), INK);
    }

    /** The main action. */
    static Button bigKey(Context c, String label, View.OnClickListener click) {
        Button b = styled(plain(c, label, click), keyShape(c, 0xFF8E261E, 0xFFC8392E), LEGEND);
        b.setTextSize(19);
        return b;
    }

    /** A small outlined button on the blue screen. */
    static Button screenButton(Context c, String label, View.OnClickListener click) {
        GradientDrawable d = box(c, SCREEN_DEEP, 4);
        d.setStroke(dp(c, 1), SCREEN_DIM);
        Button b = styled(plain(c, label, click), d, SCREEN_TEXT);
        b.setTypeface(font(c));
        b.setTextSize(17);
        return b;
    }

    /** Puts a little lamp in front of a key's legend. */
    static void lamp(Button b, boolean on) {
        Context c = b.getContext();
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(on ? LED_ON : LED_OFF);
        d.setStroke(dp(c, 1), 0x66000000);
        d.setBounds(0, 0, dp(c, 9), dp(c, 9));
        b.setCompoundDrawables(d, null, null, null);
        b.setCompoundDrawablePadding(dp(c, 5));
        int side = dp(c, 10);
        b.setPadding(side, 0, side, dp(c, 2));
    }

    /** Beige all the way to the edges, with the content kept clear of the system bars. */
    static View inCase(android.app.Activity activity, View content) {
        android.view.Window window = activity.getWindow();
        window.setStatusBarColor(CASE);             // ignored from Android 15, where the frame shows through
        window.setNavigationBarColor(CASE);
        window.getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        android.widget.FrameLayout frame = new android.widget.FrameLayout(activity);
        frame.setBackgroundColor(CASE);
        frame.setFitsSystemWindows(true);
        frame.addView(content);
        return frame;
    }

    private Ui() {}
}
