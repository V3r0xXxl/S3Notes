package ru.sticks3.remote;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.widget.RemoteViews;

/**
 * Виджет на рабочем столе: «＋ Заметка» и «🎤 Голос».
 * Открывает быструю заметку, которая сразу отправляет текст на StickS3.
 */
public class QuickNoteWidget extends AppWidgetProvider {
    public static final String ACTION_REFRESH = "ru.sticks3.remote.WIDGET_REFRESH";

    @Override public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        for (int i = 0; i < ids.length; i++) render(c, m, ids[i]);
    }

    @Override public void onReceive(Context c, Intent i) {
        super.onReceive(c, i);
        if (ACTION_REFRESH.equals(i.getAction())) updateAll(c);
    }

    public static void updateAll(Context c) {
        try {
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            int[] ids = m.getAppWidgetIds(new ComponentName(c, QuickNoteWidget.class));
            for (int i = 0; i < ids.length; i++) render(c, m, ids[i]);
        } catch (Exception e) { /* виджетов нет */ }
    }

    private static void render(Context c, AppWidgetManager m, int id) {
        SharedPreferences p = c.getSharedPreferences("s3", Context.MODE_PRIVATE);
        int count = p.getInt("w_count", -1);
        String title = p.getString("w_title", "");
        String sub;
        if (count >= 0) sub = count + " заметок" + (title.length() > 0 ? " · " + title : "");
        else if (title.length() > 0) sub = "Последняя: " + title;
        else sub = "Быстрая заметка на StickS3";

        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget_quicknote);
        v.setTextViewText(R.id.w_sub, sub);

        Intent add = new Intent(c, QuickNoteActivity.class);
        add.putExtra("voice", false);
        Intent voice = new Intent(c, QuickNoteActivity.class);
        voice.putExtra("voice", true);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE;
        PendingIntent pa = PendingIntent.getActivity(c, 101, add, flags);
        PendingIntent pv = PendingIntent.getActivity(c, 102, voice, flags);
        v.setOnClickPendingIntent(R.id.w_add, pa);
        v.setOnClickPendingIntent(R.id.w_title, pa);
        v.setOnClickPendingIntent(R.id.w_sub, pa);
        v.setOnClickPendingIntent(R.id.w_voice, pv);
        m.updateAppWidget(id, v);
    }
}
