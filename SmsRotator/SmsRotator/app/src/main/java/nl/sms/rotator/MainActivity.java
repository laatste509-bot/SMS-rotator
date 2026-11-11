package nl.sms.rotator;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.telephony.SmsManager;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class MainActivity extends Activity {

    private static final int REQ_PICK = 1;
    private static final int REQ_PERM = 2;
    private static final String ACTION_SENT = "nl.sms.rotator.SENT";

    private static final int START_BOXES = 5;
    private static final int MAX_BOXES = 30;

    private String fileName = "";
    private EditText addNumberEdit, delayEdit;
    private final List<String[]> numbers = new ArrayList<>();
    private final Set<String> numberSet = new HashSet<>();
    private final StringBuilder sentText = new StringBuilder();
    private LinearLayout msgContainer;
    private final List<EditText> msgBoxes = new ArrayList<>();
    private final TextWatcher watcher = new TextWatcher() {
        public void beforeTextChanged(CharSequence s, int a, int c, int d) { }
        public void onTextChanged(CharSequence s, int a, int c, int d) { }
        public void afterTextChanged(Editable e) { updateInfo(); }
    };
    private TextView numbersInfo, messagesInfo, status, failedLog, sentLog;
    private Button startBtn, stopBtn;
    private SharedPreferences prefs;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private List<String[]> queue = new ArrayList<>();
    private List<String> msgs = new ArrayList<>();
    private int pos, ok, fail, reqCounter;
    private long delayMs = 2000;
    private boolean running;
    private final StringBuilder failed = new StringBuilder();

    private final BroadcastReceiver sentReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            if (getResultCode() == Activity.RESULT_OK) {
                ok++;
            } else {
                fail++;
                failed.append(i.getStringExtra("to")).append("\n");
                failedLog.setText("Mislukt:\n" + failed);
            }
            updateStatus();
        }
    };

    private final Runnable sendNext = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            if (pos >= queue.size()) {
                finishSending();
                return;
            }
            String[] r = queue.get(pos);
            String text = msgs.get(pos % msgs.size()).replace("{naam}", r[1]);
            try {
                SmsManager sm = Build.VERSION.SDK_INT >= 31
                        ? getSystemService(SmsManager.class)
                        : SmsManager.getDefault();
                ArrayList<String> parts = sm.divideMessage(text);
                ArrayList<PendingIntent> sentIntents = new ArrayList<>();
                for (int k = 0; k < parts.size(); k++) {
                    if (k < parts.size() - 1) {
                        sentIntents.add(null);
                    } else {
                        Intent in = new Intent(ACTION_SENT).setPackage(getPackageName());
                        in.putExtra("to", r[0]);
                        sentIntents.add(PendingIntent.getBroadcast(MainActivity.this,
                                reqCounter++, in,
                                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
                    }
                }
                sm.sendMultipartTextMessage(r[0], null, parts, sentIntents, null);
                sentLog.setText((pos + 1) + ": " + r[0]);
            } catch (Exception ex) {
                fail++;
                failed.append(r[0]).append(" (").append(ex.getMessage()).append(")\n");
                failedLog.setText("Mislukt:\n" + failed);
            }
            pos++;
            updateStatus();
            handler.postDelayed(this, delayMs);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("sms", MODE_PRIVATE);

        ScrollView sv = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(24));
        sv.addView(root);
        setContentView(sv);

        root.addView(label("1. Telefoonnummers", true));
        Button importBtn = new Button(this);
        importBtn.setText("Bestand");
        importBtn.setOnClickListener(v -> pickFile());
        root.addView(importBtn);
        addNumberEdit = new EditText(this);
        addNumberEdit.setInputType(InputType.TYPE_CLASS_PHONE);
        addNumberEdit.setHint("Of typ hier één nummer");
        root.addView(addNumberEdit);
        Button addNumBtn = new Button(this);
        addNumBtn.setText("Nummer toevoegen");
        addNumBtn.setOnClickListener(v -> {
            String[] r = parseLine(addNumberEdit.getText().toString());
            if (r == null) {
                Toast.makeText(this, "Geen geldig nummer", Toast.LENGTH_SHORT).show();
            } else if (addNumber(r)) {
                addNumberEdit.setText("");
                updateInfo();
            } else {
                Toast.makeText(this, "Staat al in de lijst", Toast.LENGTH_SHORT).show();
            }
        });
        root.addView(addNumBtn);
        numbersInfo = label("", false);
        root.addView(numbersInfo);

        root.addView(label("2. Teksten (elke tekst in een eigen vakje)", true));
        msgContainer = new LinearLayout(this);
        msgContainer.setOrientation(LinearLayout.VERTICAL);
        root.addView(msgContainer);
        Button addBoxBtn = new Button(this);
        addBoxBtn.setText("+ Extra tekstvak");
        addBoxBtn.setOnClickListener(v -> {
            if (msgBoxes.size() >= MAX_BOXES) {
                Toast.makeText(this, "Maximaal " + MAX_BOXES + " tekstvakken", Toast.LENGTH_SHORT).show();
            } else {
                addBox("");
                updateInfo();
            }
        });
        root.addView(addBoxBtn);
        messagesInfo = label("", false);
        root.addView(messagesInfo);

        root.addView(label("3. Milliseconden (ms) tussen twee sms'jes", true));
        delayEdit = new EditText(this);
        delayEdit.setInputType(InputType.TYPE_CLASS_NUMBER);
        delayEdit.setText(prefs.getString("delay", "2000"));
        root.addView(delayEdit);

        startBtn = new Button(this);
        startBtn.setText("Start versturen");
        startBtn.setOnClickListener(v -> onStartClicked());
        root.addView(startBtn);

        stopBtn = new Button(this);
        stopBtn.setText("Stop");
        stopBtn.setEnabled(false);
        stopBtn.setOnClickListener(v -> stopSending("Gestopt"));
        root.addView(stopBtn);

        Button resetBtn = new Button(this);
        resetBtn.setText("Reset (alles wissen)");
        resetBtn.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("Alles wissen?")
                .setMessage("Alle nummers, teksten en instellingen worden verwijderd.")
                .setPositiveButton("Wissen", (d, w) -> resetAll())
                .setNegativeButton("Annuleer", null)
                .show());
        root.addView(resetBtn);

        status = label("", true);
        root.addView(status);
        failedLog = label("", false);
        root.addView(failedLog);
        sentLog = label("", false);
        root.addView(sentLog);

        loadNumbers();
        loadBoxes();

        updateInfo();

        IntentFilter f = new IntentFilter(ACTION_SENT);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(sentReceiver, f, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(sentReceiver, f);
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        SharedPreferences.Editor ed = prefs.edit();
        ed.putString("numbers", serializeNumbers());
        ed.putString("filename", fileName);
        ed.putString("delay", delayEdit.getText().toString());
        ed.putInt("msgcount", msgBoxes.size());
        for (int i = 0; i < msgBoxes.size(); i++) {
            ed.putString("msg" + i, msgBoxes.get(i).getText().toString());
        }
        ed.remove("messages");
        ed.apply();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        handler.removeCallbacksAndMessages(null);
        try {
            unregisterReceiver(sentReceiver);
        } catch (Exception ignored) { }
    }

    // ---------- UI helpers ----------

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private TextView label(String t, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(t);
        tv.setPadding(0, dp(12), 0, dp(4));
        if (bold) tv.setTextSize(16);
        return tv;
    }

    private EditText multiline(String hint) {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        e.setGravity(Gravity.TOP | Gravity.START);
        e.setMinLines(5);
        e.setMaxLines(10);
        e.setHorizontallyScrolling(false);
        e.setHint(hint);
        return e;
    }

    private void updateInfo() {
        numbersInfo.setText((fileName.isEmpty() ? "Lijst" : fileName)
                + " : " + numbers.size() + " nummers");
        messagesInfo.setText(collectMessages().size() + " teksten ingevuld");
    }

    private void updateStatus() {
        status.setText("Verstuurd: " + pos + "/" + queue.size()
                + " · bevestigd: " + ok + " · mislukt: " + fail);
    }

    // ---------- Parsing ----------

    private static String[] parseLine(String line) {
        String[] tokens = line.replace("﻿", "").split("[,;\\t]");
        String num = null;
        String name = "";
        for (String raw : tokens) {
            String t = raw.replace("\"", "").trim();
            if (t.isEmpty()) continue;
            if (num == null && looksLikeNumber(t)) {
                num = normalize(t);
            } else if (name.isEmpty()) {
                name = t;
            }
        }
        return num == null ? null : new String[]{num, name};
    }

    private static boolean looksLikeNumber(String t) {
        if (!t.matches("^[+0-9()\\-\\s./]{6,}$")) return false;
        int digits = 0;
        for (char c : t.toCharArray()) if (Character.isDigit(c)) digits++;
        return digits >= 6;
    }

    private static String normalize(String t) {
        StringBuilder sb = new StringBuilder();
        for (char c : t.toCharArray()) {
            if (Character.isDigit(c)) sb.append(c);
            else if (c == '+' && sb.length() == 0) sb.append(c);
        }
        return sb.toString();
    }

    private boolean addNumber(String[] r) {
        if (!numberSet.add(r[0])) return false;
        numbers.add(r);
        return true;
    }

    private String serializeNumbers() {
        StringBuilder sb = new StringBuilder();
        for (String[] r : numbers) {
            sb.append(r[0]);
            if (!r[1].isEmpty()) sb.append(",").append(r[1]);
            sb.append("\n");
        }
        return sb.toString();
    }

    private void loadNumbers() {
        numbers.clear();
        numberSet.clear();
        fileName = prefs.getString("filename", "");
        for (String line : prefs.getString("numbers", "").split("\\r?\\n")) {
            String[] r = parseLine(line);
            if (r != null) addNumber(r);
        }
    }

    // Elk vakje is één tekst; lege regels binnen een tekst blijven behouden.
    private List<String> collectMessages() {
        List<String> out = new ArrayList<>();
        for (EditText e : msgBoxes) {
            String t = e.getText().toString().trim();
            if (!t.isEmpty()) out.add(t);
        }
        return out;
    }

    private void addBox(String text) {
        int n = msgBoxes.size() + 1;
        msgContainer.addView(label("Tekst " + n, false));
        EditText e = multiline("Tekst " + n + " (gebruik {naam} voor de naam)");
        e.setMinLines(3);
        e.setText(text);
        e.addTextChangedListener(watcher);
        msgBoxes.add(e);
        msgContainer.addView(e);
    }

    private void loadBoxes() {
        msgContainer.removeAllViews();
        msgBoxes.clear();
        if (prefs.contains("msgcount")) {
            int n = Math.max(1, Math.min(MAX_BOXES, prefs.getInt("msgcount", START_BOXES)));
            for (int i = 0; i < n; i++) addBox(prefs.getString("msg" + i, ""));
            return;
        }
        // Oude versie: alle teksten stonden in één vak, één per regel
        String old = prefs.getString("messages", "");
        if (!old.isEmpty()) {
            for (String line : old.split("\\r?\\n")) {
                if (!line.trim().isEmpty() && msgBoxes.size() < MAX_BOXES) addBox(line.trim());
            }
        }
        while (msgBoxes.size() < START_BOXES) addBox("");
    }

    // ---------- Import ----------

    private void pickFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("text/plain");
        // Open de kiezer in de interne opslag: /storage/emulated/0
        i.putExtra(DocumentsContract.EXTRA_INITIAL_URI,
                DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:"));
        startActivityForResult(i, REQ_PICK);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PICK || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        String name = "bestand.txt";
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0 && c.getString(idx) != null) name = c.getString(idx);
            }
        } catch (Exception ignored) { }
        if (!name.toLowerCase().endsWith(".txt")) {
            Toast.makeText(this, "Alleen .txt bestanden zijn toegestaan", Toast.LENGTH_LONG).show();
            return;
        }
        try (InputStream is = getContentResolver().openInputStream(uri)) {
            if (is == null) throw new Exception("Bestand niet te openen");
            fileName = name;
            BufferedReader br = new BufferedReader(new InputStreamReader(is, "UTF-8"));
            String line;
            int n = 0;
            while ((line = br.readLine()) != null) {
                String[] r = parseLine(line);
                if (r != null && addNumber(r)) n++;
            }
            updateInfo();
            Toast.makeText(this, n + " nieuwe nummers toegevoegd (totaal " + numbers.size() + ")",
                    Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Importeren mislukt: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    // ---------- Sending ----------

    private void onStartClicked() {
        if (checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.SEND_SMS}, REQ_PERM);
            return;
        }
        queue = new ArrayList<>(numbers);
        msgs = collectMessages();
        if (queue.isEmpty()) {
            Toast.makeText(this, "Geen geldige nummers", Toast.LENGTH_LONG).show();
            return;
        }
        if (msgs.isEmpty()) {
            Toast.makeText(this, "Voer minstens één tekst in", Toast.LENGTH_LONG).show();
            return;
        }
        long ms = 2000;
        try {
            ms = Long.parseLong(delayEdit.getText().toString().trim());
        } catch (Exception ignored) { }
        delayMs = Math.max(100, ms);

        new AlertDialog.Builder(this)
                .setTitle("Versturen?")
                .setMessage(queue.size() + " sms'jes met " + msgs.size()
                        + " verschillende teksten, om de " + delayMs + " ms.")
                .setPositiveButton("Start", (d, w) -> beginSending())
                .setNegativeButton("Annuleer", null)
                .show();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == REQ_PERM && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            onStartClicked();
        } else if (code == REQ_PERM) {
            Toast.makeText(this, "Zonder sms-toestemming kan de app niets versturen", Toast.LENGTH_LONG).show();
        }
    }

    private void beginSending() {
        pos = 0;
        ok = 0;
        fail = 0;
        failed.setLength(0);
        failedLog.setText("");
        sentText.setLength(0);
        sentLog.setText("");
        running = true;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        startBtn.setEnabled(false);
        stopBtn.setEnabled(true);
        updateStatus();
        handler.post(sendNext);
    }

    private void stopSending(String why) {
        running = false;
        handler.removeCallbacks(sendNext);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        startBtn.setEnabled(true);
        stopBtn.setEnabled(false);
        status.setText(why + " — verstuurd: " + pos + "/" + queue.size()
                + " · bevestigd: " + ok + " · mislukt: " + fail);
    }

    private void finishSending() {
        stopSending("Klaar");
    }

    private void resetAll() {
        running = false;
        handler.removeCallbacks(sendNext);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        startBtn.setEnabled(true);
        stopBtn.setEnabled(false);
        queue = new ArrayList<>();
        msgs = new ArrayList<>();
        pos = 0;
        ok = 0;
        fail = 0;
        failed.setLength(0);
        numbers.clear();
        numberSet.clear();
        fileName = "";
        addNumberEdit.setText("");
        sentText.setLength(0);
        sentLog.setText("");
        msgContainer.removeAllViews();
        msgBoxes.clear();
        while (msgBoxes.size() < START_BOXES) addBox("");
        delayEdit.setText("2000");
        status.setText("");
        failedLog.setText("");
        prefs.edit().clear().apply();
        updateInfo();
        Toast.makeText(this, "Alles gewist", Toast.LENGTH_SHORT).show();
    }
}
