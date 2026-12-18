package org.andhub.feasibility.sms;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.telephony.SmsManager;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.text.InputType;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.BooleanSupplier;

final class Probe {
    static final String PERMISSION = Manifest.permission.SEND_SMS;
    private static final String FIXTURE = "ANDHUB-P004-R3-9D71";
    private static final int FROM_SLOT = 1;

    private Probe() {}

    static void addCheck(Activity activity, LinearLayout content, BooleanSupplier hasPermission) {
        activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        EditText recipient = new EditText(activity);
        recipient.setInputType(InputType.TYPE_CLASS_PHONE);
        recipient.setHint("Your SIM 1 test number");
        recipient.setSaveEnabled(false);
        content.addView(recipient);

        Button request = new Button(activity);
        request.setText("Allow SIM slot lookup");
        request.setOnClickListener(view -> activity.requestPermissions(
                new String[]{Manifest.permission.READ_PHONE_STATE}, 2));
        content.addView(request);

        TextView status = new TextView(activity);
        Button review = new Button(activity);
        review.setText("Review one test SMS from SIM 2");
        review.setOnClickListener(view -> {
            String number = recipient.getText().toString().trim();
            if (!number.matches("(?:\\+251|0)[79][0-9]{8}")) {
                status.setText("Enter your Ethiopian mobile test line on SIM 1.");
                return;
            }
            int subscription = subscription(activity);
            if (!hasPermission.getAsBoolean() || subscription < 0) {
                status.setText("Both permissions and an active SIM 2 are required.");
                return;
            }
            new AlertDialog.Builder(activity)
                    .setTitle("Send one carrier test SMS?")
                    .setMessage("From SIM 2\nTo " + number + "\n\n" + FIXTURE + "\n\nStandard SMS charges may apply.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Send one SMS", (dialog, button) -> {
                        if (!hasPermission.getAsBoolean() || subscription(activity) != subscription ||
                                activity.getSystemService(KeyguardManager.class).isKeyguardLocked()) {
                            status.setText("Dispatch skipped. Check the permissions, SIM and screen lock.");
                            return;
                        }
                        dispatch(activity, number, subscription, status);
                        recipient.setText("");
                        review.setEnabled(false);
                    }).show();
        });
        content.addView(review);

        Button refresh = new Button(activity);
        refresh.setText("Refresh callback status");
        refresh.setOnClickListener(view -> status.setText(CarrierResult.summary(activity)));
        content.addView(refresh);
        content.addView(status);
        review.setEnabled(!CarrierResult.state(activity).getBoolean("claimed", false));
        status.setText(CarrierResult.summary(activity));
    }

    private static int subscription(Activity activity) {
        if (activity.checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            return -1;
        }
        try {
            SubscriptionInfo slot = activity.getSystemService(SubscriptionManager.class)
                    .getActiveSubscriptionInfoForSimSlotIndex(FROM_SLOT);
            return slot == null ? -1 : slot.getSubscriptionId();
        } catch (SecurityException | UnsupportedOperationException ignored) {
            return -1;
        }
    }

    @SuppressWarnings("deprecation")
    private static void dispatch(Activity activity, String number, int subscription, TextView status) {
        SharedPreferences ledger = CarrierResult.state(activity);
        if (ledger.getBoolean("claimed", false) || !ledger.edit().putBoolean("claimed", true).commit()) {
            status.setText("Attempt already claimed or storage unavailable.");
            return;
        }
        try {
            SmsManager radio = Build.VERSION.SDK_INT >= 31
                    ? activity.getSystemService(SmsManager.class).createForSubscriptionId(subscription)
                    : SmsManager.getSmsManagerForSubscriptionId(subscription);
            radio.sendTextMessage(number, null, FIXTURE,
                    callback(activity, CarrierResult.SENT, 1), callback(activity, CarrierResult.DELIVERY, 2));
        } catch (RuntimeException ignored) {
            ledger.edit().putString("dispatch", "error").commit();
        }
        status.setText(CarrierResult.summary(activity));
    }

    private static PendingIntent callback(Context context, String action, int requestCode) {
        return PendingIntent.getBroadcast(context, requestCode,
                new Intent(context, CarrierResult.class).setAction(action),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_ONE_SHOT);
    }
}
