package org.andhub.feasibility.sms;

import android.Manifest;
import android.app.Activity;
import android.database.Cursor;
import android.provider.Telephony;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.BooleanSupplier;

final class Probe {
    static final String PERMISSION = Manifest.permission.READ_SMS;
    private static final String FIXTURE = "ANDHUB-P0-02-FIXTURE-7B3F";

    private Probe() {}

    static void addCheck(Activity activity, LinearLayout content, BooleanSupplier hasPermission) {
        Button check = new Button(activity);
        check.setText("Check for synthetic fixture");

        TextView result = new TextView(activity);
        content.addView(check);
        content.addView(result);
        check.setOnClickListener(view -> {
            if (!hasPermission.getAsBoolean()) {
                result.setText("Permission denied. Provider query skipped.");
                return;
            }
            check.setEnabled(false);
            result.setText("Checking fixture");
            new Thread(() -> {
                String outcome = findFixture(activity);
                activity.runOnUiThread(() -> {
                    result.setText(outcome);
                    check.setEnabled(true);
                });
            }, "fixture-check").start();
        });
    }

    private static String findFixture(Activity activity) {
        try (Cursor cursor = activity.getContentResolver().query(
                Telephony.Sms.Inbox.CONTENT_URI,
                new String[]{Telephony.Sms.Inbox._ID},
                Telephony.Sms.Inbox.BODY + " = ?",
                new String[]{FIXTURE},
                null)) {
            if (cursor == null) {
                return "Provider returned no cursor";
            }
            return cursor.moveToFirst() ? "Synthetic fixture found" : "Synthetic fixture absent";
        } catch (SecurityException ignored) {
            return "Provider denied the query";
        } catch (RuntimeException ignored) {
            return "Provider unavailable";
        }
    }
}
