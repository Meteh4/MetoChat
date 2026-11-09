package com.metoly.manualrustchain;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

/** Separate synthetic JNI packaging spike; no product keys or network access. */
public final class MainActivity extends Activity {
    private static native int syntheticStatus();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        TextView text = new TextView(this);
        text.setPadding(40, 120, 40, 40);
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
