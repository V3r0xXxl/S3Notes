package ru.sticks3.remote;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import org.json.JSONObject;

/**
 * Быстрая заметка: пишем текст или диктуем голосом и одной кнопкой отправляем на StickS3.
 * Открывается из виджета, из главного экрана и кнопкой «Голос».
 */
public class QuickNoteActivity extends Activity {
    private static final int REQ_MIC = 11;
    private static final int REQ_SYS_VOICE = 12;

    private EditText text;
    private TextView status;
    private Button mic;
    private CheckBox autoSend;
    private SpeechRecognizer sr;
    private boolean listening = false;
    private boolean sending = false;
    private boolean wantVoice = false;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        Conn.init(this);
        wantVoice = getIntent().getBooleanExtra("voice", false);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Ui.BG);
        root.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 10));

        TextView title = Ui.text(this, "Быстрая заметка", 18, Ui.TEXT, true);
        root.addView(title);
        status = Ui.text(this, "Текст уйдёт на StickS3", 12, Ui.DIM, false);
        status.setSingleLine(false);
        root.addView(status, Ui.margin(this, -1, -2, 0, 2, 0, 8));

        text = new EditText(this);
        text.setGravity(Gravity.TOP | Gravity.START);
        text.setTextColor(Ui.TEXT);
        text.setTextSize(16);
        text.setHint("Что записать?");
        text.setHintTextColor(Ui.DIM);
        text.setBackground(Ui.bg(0xFF08111A, Ui.STROKE, 12, this));
        text.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10));
        text.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        text.setMinLines(4);
        root.addView(text, Ui.margin(this, -1, Ui.dp(this, 120), 0, 0, 0, 8));

        autoSend = new CheckBox(this);
        autoSend.setText("Отправлять сразу после диктовки");
        autoSend.setTextColor(Ui.DIM);
        autoSend.setTextSize(13);
        autoSend.setChecked(Conn.prefs().getBoolean("qs_autosend", true));
        root.addView(autoSend);

        LinearLayout row = Ui.row(this);
        mic = Ui.button(this, "🎤 Голос", Ui.ACCENT, Ui.CARD, Ui.STROKE);
        mic.setTextSize(16);
        Ui.click(mic, new Runnable() { public void run() { voice(); } });
        Button send = Ui.button(this, "Отправить", 0xFF00151F, Ui.ACCENT, Ui.ACCENT);
        send.setTextSize(16);
        Ui.click(send, new Runnable() { public void run() { send(); } });
        row.addView(mic, Ui.lp(0, Ui.dp(this, 48), 1));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1.4f);
        sp.leftMargin = Ui.dp(this, 8);
        row.addView(send, sp);
        root.addView(row, Ui.margin(this, -1, -2, 0, 4, 0, 0));

        Button close = Ui.button(this, "Закрыть", Ui.DIM, 0x00000000, 0);
        close.setTextSize(13);
        Ui.click(close, new Runnable() { public void run() { finish(); } });
        root.addView(close, Ui.margin(this, -1, Ui.dp(this, 36), 0, 2, 0, 0));

        setContentView(root);
        if (wantVoice) Conn.postDelayed(new Runnable() { public void run() { voice(); } }, 250);
    }

    @Override protected void onDestroy() {
        stopListening();
        super.onDestroy();
    }

    // ---------- голос ----------
    private void voice() {
        if (listening) { stopListening(); return; }
        if (Build.VERSION.SDK_INT >= 23 && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        startRecognizer();
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] r) {
        if (code == REQ_MIC) {
            if (r.length > 0 && r[0] == PackageManager.PERMISSION_GRANTED) startRecognizer();
            else {
                status.setText("Без доступа к микрофону можно только печатать (или нажмите 🎤 на клавиатуре).");
                systemVoice();
            }
        }
    }

    private void setListening(boolean on, String msg) {
        listening = on;
        if (mic != null) mic.setText(on ? "■ Стоп" : "🎤 Голос");
        if (msg != null) status.setText(msg);
    }

    private void startRecognizer() {
        try {
            if (!SpeechRecognizer.isRecognitionAvailable(this)) { systemVoice(); return; }
            if (sr == null) sr = SpeechRecognizer.createSpeechRecognizer(this);
            sr.setRecognitionListener(new RecognitionListener() {
                public void onReadyForSpeech(Bundle p) { setListening(true, "Говорите…"); }
                public void onBeginningOfSpeech() { }
                public void onRmsChanged(float v) { }
                public void onBufferReceived(byte[] b) { }
                public void onEndOfSpeech() { setListening(false, "Распознаю…"); }
                public void onError(int e) {
                    setListening(false, "Не расслышал (" + errText(e) + "). Попробуйте ещё раз или напечатайте.");
                }
                public void onResults(Bundle r) {
                    setListening(false, "Готово");
                    String s = best(r);
                    if (s.length() == 0) { status.setText("Ничего не распознано — попробуйте ещё раз."); return; }
                    append(s);
                    if (autoSend.isChecked()) send();
                }
                public void onPartialResults(Bundle r) {
                    String s = best(r);
                    if (s.length() > 0) status.setText("… " + s);
                }
                public void onEvent(int t, Bundle p) { }
            });
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, java.util.Locale.getDefault().toString());
            i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
            i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Диктуйте заметку");
            sr.startListening(i);
            setListening(true, "Говорите…");
        } catch (Exception e) {
            setListening(false, null);
            systemVoice();
        }
    }

    private void stopListening() {
        if (sr != null && listening) { try { sr.cancel(); } catch (Exception e) { /* ignore */ } }
        setListening(false, null);
    }

    /** Запасной путь: системное окно распознавания речи (работает даже без своих разрешений). */
    private void systemVoice() {
        try {
            Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
            i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, java.util.Locale.getDefault().toString());
            i.putExtra(RecognizerIntent.EXTRA_PROMPT, "Диктуйте заметку");
            startActivityForResult(i, REQ_SYS_VOICE);
        } catch (Exception e) {
            status.setText("На телефоне нет сервиса распознавания речи. Включите голосовой ввод в настройках клавиатуры.");
        }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        if (req == REQ_SYS_VOICE) {
            if (res == RESULT_OK && data != null) {
                ArrayList<String> r = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                if (r != null && r.size() > 0 && r.get(0).trim().length() > 0) {
                    append(r.get(0).trim());
                    if (autoSend.isChecked()) send();
                }
            }
            return;
        }
        super.onActivityResult(req, res, data);
    }

    private static String best(Bundle r) {
        if (r == null) return "";
        ArrayList<String> l = r.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        return (l == null || l.isEmpty()) ? "" : l.get(0).trim();
    }

    private static String errText(int e) {
        switch (e) {
            case SpeechRecognizer.ERROR_NO_MATCH: return "не разобрал слова";
            case SpeechRecognizer.ERROR_SPEECH_TIMEOUT: return "тишина";
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT: return "нет сети для распознавания";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS: return "нет разрешения";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY: return "сервис занят";
            default: return "код " + e;
        }
    }

    private void append(String s) {
        String cur = text.getText().toString().trim();
        text.setText(cur.length() == 0 ? s : cur + " " + s);
        text.setSelection(text.getText().length());
    }

    // ---------- отправка ----------
    private void send() {
        final String body = text.getText().toString().trim();
        if (body.length() == 0) { status.setText("Пустая заметка — напишите или продиктуйте текст."); return; }
        if (sending) return;
        sending = true;
        status.setText("Отправляю на StickS3…");
        final String title = Backup.firstLine(body);
        Conn.run(new Job() {
            public void work() throws Exception {
                Link l = Conn.link();
                if (l == null) l = Conn.reconnectLast(null);
                int id = l.noteNew(title);
                l.notePut(id, body);
                Conn.prefs().edit().putString("w_title", title).apply();
            }
            public void done() {
                sending = false;
                Ui.toast(QuickNoteActivity.this, "Сохранено на StickS3");
                Conn.prefs().edit().putBoolean("qs_autosend", autoSend.isChecked()).apply();
                QuickNoteWidget.updateAll(QuickNoteActivity.this);
                finish();
            }
            public void fail(Exception e) {
                sending = false;
                status.setText("Не отправлено: " + Ui.err(e) + "\nПроверьте подключение (кнопка «Сменить подключение»).");
            }
        });
    }
}
