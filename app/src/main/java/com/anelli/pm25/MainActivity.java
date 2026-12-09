package com.anelli.pm25;

import android.app.Activity;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Settings: the PurpleAir READ key and sensor index, kept only on this phone. */
public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        SharedPreferences p = Data.prefs(this);
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        l.setPadding(pad, pad * 2, pad, pad);

        TextView h = new TextView(this);
        h.setText("PM2.5 Brescia widget\n\nPaste your PurpleAir READ key, save, then add the widget from the home screen (long-press → Widgets). Tap the widget to update it now.\n\nPurpleAir is checked at most hourly 06:00–24:00 from October to April, and once after 07:00 and once after 19:00 from May to September. ARPA values are daily means published the next day.\n");
        h.setTextSize(15);
        l.addView(h);

        EditText key = new EditText(this);
        key.setHint("PurpleAir READ key");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        key.setText(p.getString("key", ""));
        l.addView(key);

        EditText sid = new EditText(this);
        sid.setHint("Sensor index");
        sid.setInputType(InputType.TYPE_CLASS_NUMBER);
        sid.setText(p.getString("sid", Data.DEFAULT_SENSOR));
        l.addView(sid);

        TextView status = new TextView(this);
        Button save = new Button(this);
        save.setText("Save and update");
        save.setOnClickListener(v -> {
            p.edit().putString("key", key.getText().toString().trim())
                    .putString("sid", sid.getText().toString().trim())
                    .putLong("paLast", 0).apply();
            status.setText("Saved. Updating the widget…");
            new Thread(() -> {
                Data.update(getApplicationContext(), true);
                String err = Data.prefs(this).getString("paErr", null);
                runOnUiThread(() -> status.setText(err == null ? "Saved. Widget updated." : err));
            }).start();
        });
        l.addView(save, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        l.addView(status);
        setContentView(l);
    }
}
