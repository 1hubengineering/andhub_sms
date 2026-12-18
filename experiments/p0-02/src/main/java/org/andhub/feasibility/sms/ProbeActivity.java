package org.andhub.feasibility.sms;

import android.app.Activity;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class ProbeActivity extends Activity {
    private static final int REQUEST_SMS_PERMISSION = 1;

    private TextView status;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        float density = getResources().getDisplayMetrics().density;
        int padding = Math.round(24 * density);
        content.setPadding(padding, padding, padding, padding);
        setContentView(content);

        TextView instructions = new TextView(this);
        instructions.setText("P0-02 lab probe. Use only on a dedicated phone with synthetic SMS.");
        content.addView(instructions);

        status = new TextView(this);
        content.addView(status);

        Button request = new Button(this);
        request.setText("Request " + Probe.PERMISSION);
        request.setOnClickListener(view ->
                requestPermissions(new String[]{Probe.PERMISSION}, REQUEST_SMS_PERMISSION));
        content.addView(request);

        Probe.addCheck(this, content, this::hasPermission);
    }

    @Override
    protected void onResume() {
        super.onResume();
        showPermission();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQUEST_SMS_PERMISSION) {
            showPermission();
        }
    }

    private boolean hasPermission() {
        return checkSelfPermission(Probe.PERMISSION) == PackageManager.PERMISSION_GRANTED;
    }

    private void showPermission() {
        status.setText(Probe.PERMISSION + (hasPermission() ? " granted" : " denied")
                + "\nAndroid recommends rationale: " + shouldShowRequestPermissionRationale(Probe.PERMISSION));
    }
}
