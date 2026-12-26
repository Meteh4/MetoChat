package com.metoly.manualrustchain;

import android.app.Activity;
import android.os.Bundle;
import android.os.Build;
import android.graphics.Color;
import android.view.WindowInsets;
import android.widget.TextView;

/** Separate synthetic JNI packaging spike; no product keys or network access. */
public final class MainActivity extends Activity {
    private static native int syntheticStatus();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView text = new TextView(this);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        text.setTextColor(Color.BLACK);
        text.setBackgroundColor(Color.WHITE);
        text.setTextSize(20);
        text.setPadding(pad, pad, pad, pad);
        text.setOnApplyWindowInsetsListener((view, insets) -> {
            int top;
            int bottom;
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars());
                top = bars.top;
                bottom = bars.bottom;
            } else {
                top = insets.getSystemWindowInsetTop();
                bottom = insets.getSystemWindowInsetBottom();
            }
            view.setPadding(pad, pad + top, pad, pad + bottom);
            return insets;
        });
        try {
            System.loadLibrary("manual_chain");
            int result = syntheticStatus();
            text.setText(result == 42 ? "PASS: synthetic Rust returned 42" : "FAIL: unexpected status " + result);
        } catch (LinkageError error) {
            text.setText("FAIL: native library could not be loaded or called");
        }
        setContentView(text);
    }
}
