package pl.dyktafon;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

/** One button on the home screen: opens the app and starts recording at once, with the settings as they are (2.12). */
public class RecWidget extends AppWidgetProvider {
    static final String REC = "pl.dyktafon.REC";

    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        PendingIntent p = PendingIntent.getActivity(c, 7, new Intent(c, MainActivity.class).setAction(REC).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        android.content.res.Resources r = c.getResources(); String pk = c.getPackageName(); // no R class in this hand-built app
        RemoteViews v = new RemoteViews(pk, r.getIdentifier("widget_rec", "layout", pk));
        v.setOnClickPendingIntent(r.getIdentifier("wrec", "id", pk), p);
        for (int id : ids) m.updateAppWidget(id, v);
    }
}
