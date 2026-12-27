package com.rte.empires;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/** The bare logo on the home screen, opening the game. Launchers cut every app icon to a circle or square; a widget keeps its shape. */
public class LogoWidget extends AppWidgetProvider {
    @Override
    public void onUpdate(Context context, AppWidgetManager manager, int[] ids) {
        // the same intent as the app icon, so a running game comes to the front instead of starting again
        Intent open = new Intent(context, MainActivity.class)
                .setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.logo_widget);
        views.setOnClickPendingIntent(R.id.logo_widget, PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE));
        manager.updateAppWidget(ids, views);
    }
}
