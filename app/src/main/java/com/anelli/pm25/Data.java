package com.anelli.pm25;

import android.appwidget.AppWidgetManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.app.PendingIntent;
import android.content.SharedPreferences;
import android.widget.RemoteViews;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** Fetching, schedule and drawing for the widget. Same rules as the web page. */
final class Data {
    static final String PREFS = "pm25";
    static final String DEFAULT_SENSOR = "289578";
    static final String[][] ARPA = {{"9984", "V.Sereno"}, {"20492", "S.Polo"}, {"30158", "Broletto"}, {"20564", "Tartaglia"}};
    static final long HOUR = 60L * 60 * 1000;

    static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }

    // ---- schedule: Oct-Apr hourly 06:00-24:00; May-Sep once after 07:00 and once after 19:00 ----
    static boolean season(Calendar now) { int m = now.get(Calendar.MONTH) + 1; return m >= 10 || m <= 4; }

    static long lastSlot(Calendar now) {
        int[] hs = {7, 19};
        for (int back = 0; back < 2; back++) {
            for (int i = hs.length - 1; i >= 0; i--) {
                Calendar d = (Calendar) now.clone();
                d.add(Calendar.DAY_OF_MONTH, -back);
                d.set(Calendar.HOUR_OF_DAY, hs[i]); d.set(Calendar.MINUTE, 0); d.set(Calendar.SECOND, 0); d.set(Calendar.MILLISECOND, 0);
                if (!d.after(now)) return d.getTimeInMillis();
            }
        }
        return 0;
    }

    /** Is a PurpleAir call due? The widget wakes about every 30 minutes, so allow a few minutes of slack. */
    static boolean due(long last, Calendar now) {
        if (season(now)) {
            int h = now.get(Calendar.HOUR_OF_DAY);
            return h >= 6 && (last == 0 || now.getTimeInMillis() - last >= HOUR - 5 * 60 * 1000);
        }
        long slot = lastSlot(now);
        return last == 0 || last < slot;
    }

    // ---- network ----
    static String get(String url, String key) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(15000); c.setReadTimeout(15000);
        if (key != null) c.setRequestProperty("X-API-Key", key);
        int code = c.getResponseCode();
        BufferedReader r = new BufferedReader(new InputStreamReader(code < 400 ? c.getInputStream() : c.getErrorStream(), "UTF-8"));
        StringBuilder sb = new StringBuilder(); String line;
        while ((line = r.readLine()) != null) sb.append(line);
        r.close();
        if (code >= 400) {
            String msg = sb.toString();
            try { msg = new JSONObject(msg).optString("description", msg); } catch (Exception ignored) { }
            throw new Exception(msg);
        }
        return sb.toString();
    }

    /** US EPA correction for PurpleAir (Barkjohn et al. 2021). */
    static double epa(double cf, double rh) { return Math.max(0, 0.524 * cf - 0.0862 * rh + 5.75); }

    static void fetchPurple(Context ctx) {
        SharedPreferences p = prefs(ctx);
        String key = p.getString("key", "");
        String sid = p.getString("sid", DEFAULT_SENSOR);
        if (key.isEmpty()) { p.edit().putString("paErr", "Open the app and add the key").apply(); return; }
        try {
            JSONObject j = new JSONObject(get("https://api.purpleair.com/v1/sensors/" + URLEncoder.encode(sid, "UTF-8")
                    + "?fields=pm2.5_cf_1,humidity", key));
            JSONObject s = j.getJSONObject("sensor");
            double cf = s.getDouble("pm2.5_cf_1"), rh = s.optDouble("humidity", Double.NaN);
            double v = Double.isNaN(rh) ? cf : epa(cf, rh);
            long ts = j.optLong("data_time_stamp", j.optLong("time_stamp", System.currentTimeMillis() / 1000)) * 1000;
            p.edit().putFloat("pa", (float) v).putLong("paTs", ts).putLong("paLast", System.currentTimeMillis()).remove("paErr").apply();
        } catch (Exception e) {
            p.edit().putString("paErr", "PurpleAir: " + e.getMessage()).apply();
        }
    }

    static void fetchArpa(Context ctx) {
        SharedPreferences p = prefs(ctx);
        try {
            StringBuilder ids = new StringBuilder();
            for (String[] a : ARPA) { if (ids.length() > 0) ids.append(","); ids.append("'").append(a[0]).append("'"); }
            String where = "idsensore in(" + ids + ") AND stato='VA' AND valore>=0";
            String url = "https://www.dati.lombardia.it/resource/nicp-bhqi.json?$where=" + URLEncoder.encode(where, "UTF-8")
                    + "&$order=" + URLEncoder.encode("data DESC", "UTF-8") + "&$limit=40";
            JSONArray rows = new JSONArray(get(url, null));
            SharedPreferences.Editor e = p.edit();
            String day = "";
            for (String[] a : ARPA) {
                for (int i = 0; i < rows.length(); i++) {
                    JSONObject r = rows.getJSONObject(i);
                    if (a[0].equals(r.getString("idsensore"))) {
                        e.putFloat("arpa" + a[0], (float) r.getDouble("valore"));
                        String d = r.getString("data").substring(0, 10);
                        if (d.compareTo(day) > 0) day = d;
                        break;
                    }
                }
            }
            e.putString("arpaDay", day).putLong("arpaLast", System.currentTimeMillis()).apply();
        } catch (Exception ex) {
            p.edit().putString("arpaErr", "ARPA: " + ex.getMessage()).apply();
        }
    }

    /** Called from the widget: fetch what is due (or everything if forced), then redraw. Runs off the main thread. */
    static void update(Context ctx, boolean force) {
        SharedPreferences p = prefs(ctx);
        Calendar now = Calendar.getInstance();
        if (force || due(p.getLong("paLast", 0), now)) fetchPurple(ctx);
        // ARPA is free and changes once a day: refresh every 3 hours or when forced
        if (force || System.currentTimeMillis() - p.getLong("arpaLast", 0) > 3 * HOUR) fetchArpa(ctx);
        draw(ctx);
    }

    static int band(double v) {
        if (v <= 15) return 0xFF5CCB6F;
        if (v <= 25) return 0xFFF2D544;
        if (v <= 50) return 0xFFF39A3D;
        if (v <= 75) return 0xFFE8534A;
        return 0xFFA05CC8;
    }

    static String label(double v) {
        if (v <= 15) return "Good"; if (v <= 25) return "Fair"; if (v <= 50) return "Poor"; if (v <= 75) return "Very poor"; return "Extremely poor";
    }

    static void draw(Context ctx) {
        SharedPreferences p = prefs(ctx);
        RemoteViews rv = new RemoteViews(ctx.getPackageName(), R.layout.widget);
        if (p.contains("pa")) {
            double v = p.getFloat("pa", 0);
            rv.setTextViewText(R.id.pa, String.valueOf(Math.round(v)));
            rv.setTextColor(R.id.pa, band(v));
            rv.setTextViewText(R.id.paL, "Garden µg/m³ · " + label(v));
            String t = new SimpleDateFormat("EEE HH:mm", Locale.ITALY).format(new Date(p.getLong("paTs", 0)));
            String err = p.getString("paErr", null);
            rv.setTextViewText(R.id.paT, err != null ? err : "Reading of " + t + " · tap to update");
        } else {
            rv.setTextViewText(R.id.paT, p.getString("paErr", "Tap to update"));
        }
        String day = p.getString("arpaDay", "");
        rv.setTextViewText(R.id.arpaD, day.isEmpty() ? p.getString("arpaErr", "ARPA") : "ARPA daily mean " + day.substring(8, 10) + "/" + day.substring(5, 7));
        int[] ids = {R.id.a0, R.id.a1, R.id.a2, R.id.a3};
        for (int i = 0; i < ARPA.length; i++) {
            String k = "arpa" + ARPA[i][0];
            if (p.contains(k)) {
                double v = p.getFloat(k, 0);
                rv.setTextViewText(ids[i], ARPA[i][1] + " " + Math.round(v));
                rv.setTextColor(ids[i], band(v));
            } else rv.setTextViewText(ids[i], ARPA[i][1] + " –");
        }
        Intent tap = new Intent(ctx, PmWidget.class).setAction(PmWidget.ACTION_REFRESH);
        rv.setOnClickPendingIntent(R.id.root, PendingIntent.getBroadcast(ctx, 0, tap, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
        AppWidgetManager m = AppWidgetManager.getInstance(ctx);
        m.updateAppWidget(new ComponentName(ctx, PmWidget.class), rv);
    }
}
