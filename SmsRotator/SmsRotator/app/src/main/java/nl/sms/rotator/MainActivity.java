package nl.sms.rotator;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.widget.Button;
import android.view.View;
import android.widget.CheckBox;
import android.widget.RadioButton;
import android.widget.RadioGroup;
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

    private static final int START_BOXES = 5;
    private static final int MAX_BOXES = 30;

    private String fileName = "";
    private EditText addNumberEdit, delayEdit;
    private final RadioButton[] modeBtns = new RadioButton[3];
    private final List<CheckBox> msgActive = new ArrayList<>();
    private final List<CheckBox> msgCode = new ArrayList<>();
    private final List<String[]> numbers = new ArrayList<>();
    private final Set<String> numberSet = new HashSet<>();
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
    private boolean notifAsked;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable poll = new Runnable() {
        @Override
        public void run() {
            refreshStatus();
            handler.postDelayed(this, 500);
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

        root.addView(label("4. Volgorde van versturen", true));
        RadioGroup modeGroup = new RadioGroup(this);
        modeGroup.setOrientation(RadioGroup.VERTICAL);
        String[] modeNames = {
                "Afwisselen: nummer 1 krijgt tekst 1, nummer 2 tekst 2, enzovoort",
                "Per nummer: elk nummer krijgt alle teksten na elkaar, dan het volgende nummer",
                "Per tekst: eerst alle nummers tekst 1, daarna alle nummers tekst 2, enzovoort"};
        for (int i = 0; i < 3; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setId(View.generateViewId());
            rb.setText(modeNames[i]);
            modeBtns[i] = rb;
            modeGroup.addView(rb);
        }
        int savedMode = prefs.getInt("mode", prefs.getBoolean("pernumber", false) ? 1 : 0);
        modeBtns[Math.max(0, Math.min(2, savedMode))].setChecked(true);
        root.addView(modeGroup);

        startBtn = new Button(this);
        startBtn.setText("Start versturen");
        startBtn.setOnClickListener(v -> onStartClicked());
        root.addView(startBtn);

        stopBtn = new Button(this);
        stopBtn.setText("Stop");
        stopBtn.setEnabled(false);
        stopBtn.setOnClickListener(v -> {
            if (SendService.running) {
                startService(new Intent(this, SendService.class).setAction(SendService.ACTION_STOP));
            }
        });
        root.addView(stopBtn);

        Button resetNumBtn = new Button(this);
        resetNumBtn.setText("Reset nummers");
        resetNumBtn.setOnClickListener(v -> confirm("Nummers wissen?",
                "Alle nummers worden verwijderd. Je teksten blijven staan.", this::resetNumbers));
        root.addView(resetNumBtn);

        Button resetTextBtn = new Button(this);
        resetTextBtn.setText("Reset tekst");
        resetTextBtn.setOnClickListener(v -> confirm("Teksten wissen?",
                "Alle tekstvakken worden leeggemaakt. Je nummers blijven staan.", this::resetTexts));
        root.addView(resetTextBtn);

        Button resetBtn = new Button(this);
        resetBtn.setText("Reset alles");
        resetBtn.setOnClickListener(v -> confirm("Alles wissen?",
                "Alle nummers, teksten en instellingen worden verwijderd.", this::resetAll));
        root.addView(resetBtn);

        status = label("", true);
        root.addView(status);
        sentLog = label("", false);
        root.addView(sentLog);
        failedLog = label("", false);
        root.addView(failedLog);

        loadNumbers();
        loadBoxes();
        updateInfo();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(poll);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(poll);
        saveToPrefs();
    }

    private void saveToPrefs() {
        SharedPreferences.Editor ed = prefs.edit();
        ed.putString("numbers", serializeNumbers());
        ed.putString("filename", fileName);
        ed.putString("delay", delayEdit.getText().toString());
        ed.putInt("mode", getMode());
        ed.putInt("msgcount", msgBoxes.size());
        for (int i = 0; i < msgBoxes.size(); i++) {
            ed.putString("msg" + i, msgBoxes.get(i).getText().toString());
            ed.putBoolean("act" + i, msgActive.get(i).isChecked());
            ed.putBoolean("code" + i, msgCode.get(i).isChecked());
        }
        ed.remove("messages");
        ed.apply();
    }

    // ---------- UI helpers ----------

    private int getMode() {
        for (int i = 0; i < modeBtns.length; i++) {
            if (modeBtns[i].isChecked()) return i;
        }
        return 0;
    }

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
        messagesInfo.setText(collectMessages().size() + " teksten aangevinkt (Gebruiken)");
    }

    // Leest de status van de service uit en toont die
    private void refreshStatus() {
        boolean r = SendService.running;
        startBtn.setEnabled(!r);
        stopBtn.setEnabled(r);
        if (r || !SendService.state.isEmpty()) {
            String p = r ? "Bezig" : SendService.state;
            status.setText(p + " — verstuurd: " + SendService.pos + "/" + SendService.total
                    + " · bevestigd: " + SendService.ok + " · mislukt: " + SendService.fail);
            sentLog.setText(SendService.last);
        }
        String f = SendService.failed.toString();
        failedLog.setText(f.isEmpty() ? "" : "Mislukt:\n" + f);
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
        // Alleen vakjes die aangevinkt ("Gebruiken") en ingevuld zijn tellen mee
        for (int i = 0; i < msgBoxes.size(); i++) {
            String t = msgBoxes.get(i).getText().toString().trim();
            if (msgActive.get(i).isChecked() && !t.isEmpty()) out.add(t);
        }
        return out;
    }

    private void addBox(String text) {
        addBox(text, false, false);
    }

    private void addBox(String text, boolean active, boolean code) {
        int n = msgBoxes.size() + 1;
        msgContainer.addView(label("Tekst " + n, false));
        EditText e = multiline("Tekst " + n + " (gebruik {naam} voor de naam)");
        e.setMinLines(3);
        e.setText(text);
        e.addTextChangedListener(watcher);
        msgBoxes.add(e);
        msgContainer.addView(e);

        CheckBox a = new CheckBox(this);
        a.setText("Gebruiken (tekst telt mee)");
        a.setChecked(active);
        a.setOnCheckedChangeListener((cb, isOn) -> updateInfo());
        msgActive.add(a);
        msgContainer.addView(a);

        CheckBox c = new CheckBox(this);
        c.setText("Willekeurige code (5 tekens) boven deze tekst");
        c.setChecked(code);
        msgCode.add(c);
        msgContainer.addView(c);
    }

    private void clearBoxes() {
        msgContainer.removeAllViews();
        msgBoxes.clear();
        msgActive.clear();
        msgCode.clear();
    }

    private void loadBoxes() {
        clearBoxes();
        if (prefs.contains("msgcount")) {
            int n = Math.max(1, Math.min(MAX_BOXES, prefs.getInt("msgcount", START_BOXES)));
            for (int i = 0; i < n; i++) {
                addBox(prefs.getString("msg" + i, ""),
                        prefs.getBoolean("act" + i, false),
                        prefs.getBoolean("code" + i, false));
            }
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
        List<String> need = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.SEND_SMS);
        }
        if (Build.VERSION.SDK_INT >= 33 && !notifAsked
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.POST_NOTIFICATIONS);
            notifAsked = true;
        }
        if (!need.isEmpty()) {
            requestPermissions(need.toArray(new String[0]), REQ_PERM);
            return;
        }

        saveToPrefs();
        List<String> msgs = collectMessages();
        if (numbers.isEmpty()) {
            Toast.makeText(this, "Geen geldige nummers", Toast.LENGTH_LONG).show();
            return;
        }
        if (msgs.isEmpty()) {
            Toast.makeText(this, "Vul een tekst in en vink 'Gebruiken' aan bij minstens één tekst",
                    Toast.LENGTH_LONG).show();
            return;
        }
        long ms = 2000;
        try {
            ms = Long.parseLong(delayEdit.getText().toString().trim());
        } catch (Exception ignored) { }
        ms = Math.max(100, ms);

        final int mode = getMode();
        final int totalSms = mode == 0 ? numbers.size() : numbers.size() * msgs.size();
        String info;
        if (mode == 0) {
            info = numbers.size() + " sms'jes met " + msgs.size()
                    + " teksten (afwisselend), om de " + ms + " ms.";
        } else {
            info = numbers.size() + " nummers × " + msgs.size() + " teksten = " + totalSms
                    + (mode == 1 ? " sms'jes (alle teksten na elkaar per nummer)"
                    : " sms'jes (eerst alle nummers tekst 1, dan tekst 2, ...)")
                    + ", om de " + ms + " ms.";
        }
        final int resume = prefs.getInt("resume_pos", 0);

        if (resume > 0 && resume < totalSms) {
            new AlertDialog.Builder(this)
                    .setTitle("Versturen?")
                    .setMessage(info + "\n\nDe vorige keer waren er " + resume + " van "
                            + totalSms + " verstuurd.")
                    .setPositiveButton("Hervat (sms " + (resume + 1) + ")", (d, w) -> beginSending(resume))
                    .setNeutralButton("Opnieuw beginnen", (d, w) -> beginSending(0))
                    .setNegativeButton("Annuleer", null)
                    .show();
        } else {
            new AlertDialog.Builder(this)
                    .setTitle("Versturen?")
                    .setMessage(info)
                    .setPositiveButton("Start", (d, w) -> beginSending(0))
                    .setNegativeButton("Annuleer", null)
                    .show();
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code != REQ_PERM) return;
        if (checkSelfPermission(Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED) {
            onStartClicked();
        } else {
            Toast.makeText(this, "Zonder sms-toestemming kan de app niets versturen", Toast.LENGTH_LONG).show();
        }
    }

    private void beginSending(int startPos) {
        saveToPrefs();
        SendService.state = "";
        SendService.last = "";
        SendService.failed.setLength(0);
        status.setText("Starten...");
        Intent i = new Intent(this, SendService.class)
                .setAction(SendService.ACTION_START)
                .putExtra("start", startPos);
        startForegroundService(i);
    }

    private void confirm(String title, String message, Runnable action) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("Wissen", (d, w) -> action.run())
                .setNegativeButton("Annuleer", null)
                .show();
    }

    private void stopSendingIfRunning() {
        if (SendService.running) {
            startService(new Intent(this, SendService.class).setAction(SendService.ACTION_STOP));
        }
        SendService.state = "";
        SendService.last = "";
        SendService.pos = 0;
        SendService.ok = 0;
        SendService.fail = 0;
        SendService.total = 0;
        SendService.failed.setLength(0);
        status.setText("");
        sentLog.setText("");
        failedLog.setText("");
    }

    private void resetNumbers() {
        stopSendingIfRunning();
        numbers.clear();
        numberSet.clear();
        fileName = "";
        addNumberEdit.setText("");
        prefs.edit().remove("numbers").remove("filename").remove("resume_pos").apply();
        updateInfo();
        Toast.makeText(this, "Nummers gewist", Toast.LENGTH_SHORT).show();
    }

    private void resetTexts() {
        SharedPreferences.Editor ed = prefs.edit();
        for (int i = 0; i < MAX_BOXES; i++) {
            ed.remove("msg" + i).remove("act" + i).remove("code" + i);
        }
        ed.remove("msgcount").remove("messages").apply();
        clearBoxes();
        while (msgBoxes.size() < START_BOXES) addBox("");
        updateInfo();
        Toast.makeText(this, "Teksten gewist", Toast.LENGTH_SHORT).show();
    }

    private void resetAll() {
        stopSendingIfRunning();
        numbers.clear();
        numberSet.clear();
        fileName = "";
        addNumberEdit.setText("");
        clearBoxes();
        while (msgBoxes.size() < START_BOXES) addBox("");
        delayEdit.setText("2000");
        modeBtns[0].setChecked(true);
        prefs.edit().clear().apply();
        updateInfo();
        Toast.makeText(this, "Alles gewist", Toast.LENGTH_SHORT).show();
    }
}
