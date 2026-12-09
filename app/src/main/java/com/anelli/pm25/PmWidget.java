package com.anelli.pm25;

import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;

/** Home-screen widget. Android wakes it about every 30 minutes; Data.update decides whether PurpleAir is due. */
public class PmWidget extends AppWidgetProvider {
    static final String ACTION_REFRESH = "com.anelli.pm25.REFRESH";

    @Override
    public void onUpdate(Context ctx, AppWidgetManager m, int[] ids) { run(ctx, false); }

    @Override
    public void onReceive(Context ctx, Intent intent) {
        if (ACTION_REFRESH.equals(intent.getAction())) run(ctx, true);
        else super.onReceive(ctx, intent);
    }

    private void run(Context ctx, boolean force) {
        final PendingResult pr = goAsync();
        final Context app = ctx.getApplicationContext();
        new Thread(() -> {
            try { Data.update(app, force); } finally { pr.finish(); }
        }).start();
    }
}
