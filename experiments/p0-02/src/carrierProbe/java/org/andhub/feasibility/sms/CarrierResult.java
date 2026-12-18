package org.andhub.feasibility.sms;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.util.Log;

public final class CarrierResult extends BroadcastReceiver {
    static final String SENT = "org.andhub.feasibility.sms.CARRIER_SENT";
    static final String DELIVERY = "org.andhub.feasibility.sms.CARRIER_DELIVERY";

    @Override
    public void onReceive(Context context, Intent intent) {
        SharedPreferences ledger = state(context);
        if (!ledger.getBoolean("claimed", false)) return;
        String key;
        if (SENT.equals(intent.getAction())) key = "sent";
        else if (DELIVERY.equals(intent.getAction())) key = "delivery";
        else return;
        if (ledger.contains(key)) return;
        String result = getResultCode() == Activity.RESULT_OK ? "ok" : "uncertain";
        if (ledger.edit().putString(key, result).commit()) {
            Log.i("AndHubCarrierLab", "P004_CARRIER_CALLBACK " + key + "=" + result);
        }
    }

    static SharedPreferences state(Context context) {
        return context.getSharedPreferences("carrier-evidence", Context.MODE_PRIVATE);
    }

    static String summary(Context context) {
        SharedPreferences ledger = state(context);
        if (!ledger.getBoolean("claimed", false)) return "No test SMS attempted.";
        return "Dispatch: " + ledger.getString("dispatch", "claimed") +
                "\nSent callback: " + ledger.getString("sent", "unobserved") +
                "\nDelivery callback: " + ledger.getString("delivery", "unobserved") +
                "\nNo retries. Verify arrival on the receiving line.";
    }
}
