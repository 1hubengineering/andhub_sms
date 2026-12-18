package org.andhub.feasibility.sms;

import android.Manifest;
import android.app.Activity;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.BooleanSupplier;

final class Probe {
    static final String PERMISSION = Manifest.permission.SEND_SMS;

    private Probe() {}

    static void addCheck(Activity activity, LinearLayout content, BooleanSupplier hasPermission) {
        TextView note = new TextView(activity);
        note.setText("This probe records the permission grant only. Radio sending belongs to P0-04.");
        content.addView(note);
    }
}
