package ru.sticks3.remote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;

public class EditorActivity extends Activity {
    private int id;
    private EditText text;
    private boolean loaded = false;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Conn.init(this);
        id = getIntent().getIntExtra("id", 0);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        LinearLayout head = Ui.backBar(this, "Заметка " + id);
        Button save = Ui.button(this, "Сохранить", Ui.ACCENT, Ui.CARD, Ui.STROKE);
        Ui.click(save, new Runnable() { public void run() { save(true); } });
        head.addView(save);
        root.addView(head);

        text = new EditText(this);
        text.setGravity(Gravity.TOP | Gravity.START);
        text.setBackgroundColor(0xFF08111A);
        text.setTextColor(Ui.TEXT);
        text.setTextSize(16);
        text.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        text.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        text.setHorizontallyScrolling(false);
        root.addView(text, Ui.lp(-1, 0, 1));

        LinearLayout bottom = Ui.row(this);
        bottom.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), Ui.dp(this, 12));
        Button del = Ui.button(this, "Удалить", Ui.DANGER, Ui.CARD, 0xFF4A1D24);
        Ui.click(del, new Runnable() { public void run() { confirmDelete(); } });
        bottom.addView(del, Ui.lp(0, Ui.dp(this, 46), 1));
        Button close = Ui.button(this, "Готово", Ui.TEXT, Ui.CARD, Ui.STROKE);
        Ui.click(close, new Runnable() { public void run() { save(false); } });
        LinearLayout.LayoutParams p = Ui.margin(this, 0, Ui.dp(this, 46), 8, 0, 0, 0);
        p.weight = 1;
        bottom.addView(close, p);
        root.addView(bottom);
        setContentView(root);
        load();
    }

    private void load() {
        final Link l = Conn.link();
        if (l == null) { Ui.toast(this, "Нет подключения"); return; }
        Conn.run(new Job() {
            String s;
            public void work() throws Exception { s = l.noteGet(id); }
            public void done() { text.setText(s); loaded = true; }
            public void fail(Exception e) { Ui.toast(EditorActivity.this, "Не загрузилось: " + Ui.err(e)); }
        });
    }

    private void save(final boolean stay) {
        if (!loaded) { if (!stay) finish(); return; }
        final Link l = Conn.link();
        if (l == null) { Ui.toast(this, "Нет подключения — не сохранено"); return; }
        final String s = text.getText().toString();
        Conn.run(new Job() {
            public void work() throws Exception { l.notePut(id, s); }
            public void done() { Ui.toast(EditorActivity.this, "Сохранено"); if (!stay) finish(); }
            public void fail(Exception e) { Ui.toast(EditorActivity.this, "Не сохранено: " + Ui.err(e)); }
        });
    }

    private void confirmDelete() {
        new AlertDialog.Builder(this).setTitle("Удалить заметку?")
                .setPositiveButton("Удалить", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        Conn.run(new Job() {
                            public void work() throws Exception { Conn.link().noteDelete(id); }
                            public void done() { finish(); }
                            public void fail(Exception e) { Ui.toast(EditorActivity.this, Ui.err(e)); }
                        });
                    }
                }).setNegativeButton("Отмена", null).show();
    }

    @Override public void onBackPressed() {
        if (loaded) save(false); else super.onBackPressed();
    }
}
