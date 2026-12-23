package com.example.voice;

import android.Manifest;
import android.accessibilityservice.AccessibilityService;
import android.app.*;
import android.content.Intent;
import android.content.pm.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.*;
import android.provider.ContactsContract.CommonDataKinds.Phone;
import android.provider.Settings;
import android.speech.tts.TextToSpeech;
import android.view.accessibility.*;
import android.widget.Toast;
import java.util.Locale;
import org.json.JSONObject;
import org.vosk.*;
import org.vosk.android.*;

public class VictorService extends AccessibilityService {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Model english, hindi;
    private SpeechService mic;
    private TextToSpeech voice;
    private boolean useHindi;
    private long awakeUntil;

    @Override
    protected void onServiceConnected() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("v", "Victor", NotificationManager.IMPORTANCE_LOW));
        Notification n = new Notification.Builder(this, "v").setContentTitle("Victor is listening")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now).build();
        if (Build.VERSION.SDK_INT >= 30) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        else startForeground(1, n);
        voice = new TextToSpeech(this, s -> {});
        StorageService.unpack(this, "model-en-in", "model", m -> { english = m; listen(); },
                e -> say("Voice model failed"));
        StorageService.unpack(this, "model-hi", "model-hi", m -> hindi = m, e -> say("Hindi model failed"));
    }

    private void listen() {
        if (mic != null) { mic.stop(); mic.shutdown(); mic = null; }
        try {
            mic = new SpeechService(new Recognizer(useHindi ? hindi : english, 16000.0f), 16000.0f);
            mic.startListening(new RecognitionListener() {
                public void onPartialResult(String h) {}
                public void onResult(String h) { heard(h); }
                public void onFinalResult(String h) {}
                public void onError(Exception e) { say("Microphone error"); }
                public void onTimeout() {}
            });
        } catch (Exception e) {
            say("Could not start the microphone");
        }
    }

    private void say(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
        voice.speak(text, TextToSpeech.QUEUE_ADD, null, "v");
    }

    private void heard(String json) {
        if (voice.isSpeaking()) return;
        String text;
        try { text = new JSONObject(json).optString("text").trim(); } catch (Exception e) { return; }
        if (text.isEmpty()) return;
        String wake = useHindi ? "विक्टर" : "victor";
        int at = text.indexOf(wake);
        if (at >= 0) text = text.substring(at + wake.length()).trim();
        else if (System.currentTimeMillis() > awakeUntil) return;
        if (text.isEmpty()) {
            awakeUntil = System.currentTimeMillis() + 10000;
            say("Yes?");
            return;
        }
        awakeUntil = 0;
        long delay = 0;
        for (String task : text.split(" and | then | और ")) {
            handler.postDelayed(() -> task(task.trim()), delay);
            delay += 3000;
        }
    }

    private void task(String c) {
        try {
            if ((c.equals("hindi") || c.equals("speak hindi")) && hindi != null) {
                useHindi = true; say("Hindi mode"); listen();
            } else if (c.contains("इंग्लिश") || c.contains("अंग्रेज")) {
                useHindi = false; say("English mode"); listen();
            } else if (c.startsWith("connect") || c.contains("कनेक्ट")) {
                String name = c.replaceAll("^connect( with| to)?|से कनेक्ट.*|कनेक्ट.*", "").trim();
                startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
                say("Looking for " + name);
                handler.postDelayed(() -> tap(name, 8), 2000);
            } else if (c.startsWith("tap ")) tap(c.substring(4), 3);
            else if (c.equals("go back")) performGlobalAction(GLOBAL_ACTION_BACK);
            else if (c.equals("go home")) performGlobalAction(GLOBAL_ACTION_HOME);
            else if (c.contains("notification")) performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS);
            else if (c.equals("scroll down")) scroll(getRootInActiveWindow());
            else { say("Okay"); run(c); }
        } catch (Exception e) {
            say("Sorry, I could not do that");
        }
    }

    private void tap(String spoken, int tries) {
        String[] numbers = {"zero","one","two","three","four","five","six","seven","eight","nine"};
        for (int i = 0; i < 10; i++) spoken = spoken.replaceAll("\\b" + numbers[i] + "\\b", "" + i);
        AccessibilityNodeInfo root = getRootInActiveWindow();
        AccessibilityNodeInfo node = find(root, clean(spoken));
        while (node != null && !node.isClickable()) node = node.getParent();
        if (node != null) {
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
            say("Tapped " + spoken);
        } else if (tries > 0) {
            if (tries % 3 == 0) scroll(root);
            String name = spoken;
            handler.postDelayed(() -> tap(name, tries - 1), 1500);
        } else say("I could not find " + spoken);
    }

    private AccessibilityNodeInfo find(AccessibilityNodeInfo n, String name) {
        if (n == null) return null;
        CharSequence t = n.getText() != null ? n.getText() : n.getContentDescription();
        if (t != null && score(name, clean(t.toString())) > 0.65) return n;
        for (int i = 0; i < n.getChildCount(); i++) {
            AccessibilityNodeInfo found = find(n.getChild(i), name);
            if (found != null) return found;
        }
        return null;
    }

    private boolean scroll(AccessibilityNodeInfo n) {
        if (n == null) return false;
        if (n.isScrollable()) return n.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD);
        for (int i = 0; i < n.getChildCount(); i++) if (scroll(n.getChild(i))) return true;
        return false;
    }

    @Override
    public void startActivity(Intent i) { super.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }

    @Override public void onAccessibilityEvent(AccessibilityEvent e) {}
    @Override public void onInterrupt() {}

    @Override
    public void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (mic != null) { mic.stop(); mic.shutdown(); }
        if (voice != null) voice.shutdown();
        super.onDestroy();
    }

    private void run(String c) {
        c = c.replace("वाई फाई", "वाईफाई").replace("ब्लू टूथ", "ब्लूटूथ");
        if (c.contains("wifi") || c.contains("वाईफाई") || c.contains("वाइफाइ")) {
            startActivity(new Intent(Build.VERSION.SDK_INT >= 29
                    ? Settings.Panel.ACTION_WIFI : Settings.ACTION_WIFI_SETTINGS));
        } else if (c.contains("bluetooth") || c.contains("ब्लूटूथ")) {
            startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS));
        } else if (c.contains("settings") || c.contains("सेटिंग")) {
            startActivity(new Intent(Settings.ACTION_SETTINGS));
        } else if (c.startsWith("call ")) {
            call(c.substring(5));
        } else if (c.startsWith("open ")) {
            open(c.substring(5));
        } else if (c.contains("कॉल") || c.contains("फोन लगा") || c.contains("फ़ोन")) {
            call(c.replaceAll("को |कॉल|फोन|फ़ोन|करो|करें|कर दो|लगाओ|लगा दो", " "));
        } else if (c.contains("खोल") || c.contains("चलाओ")) {
            open(c.replaceAll("खोलो|खोलें|खोल दो|खोल|चलाओ", " "));
        } else say("Unknown command: " + c);
    }

    private String clean(String text) {
        String[][] words = {{"व्हाट्सएप", "whatsapp"}, {"वॉट्सऐप", "whatsapp"}, {"यूट्यूब", "youtube"},
                {"कैमरा", "camera"}, {"गूगल", "google"}, {"क्रोम", "chrome"}, {"फेसबुक", "facebook"},
                {"इंस्टाग्राम", "instagram"}, {"गैलरी", "gallery"}, {"घड़ी", "clock"}, {"कैलकुलेटर", "calculator"}};
        for (String[] w : words) text = text.replace(w[0], w[1]);
        if (Build.VERSION.SDK_INT >= 29) {
            text = android.icu.text.Transliterator.getInstance("Any-Latin; Latin-ASCII").transliterate(text);
        }
        return text.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
    }

    // 1 means identical, 0 means completely different.
    private double score(String a, String b) {
        if (a.isEmpty() || b.isEmpty()) return 0;
        int[] row = new int[b.length() + 1];
        for (int k = 0; k <= b.length(); k++) row[k] = k;
        for (int i = 1; i <= a.length(); i++) {
            int diagonal = row[0];
            row[0] = i;
            for (int k = 1; k <= b.length(); k++) {
                int above = row[k];
                int cost = a.charAt(i - 1) == b.charAt(k - 1) ? 0 : 1;
                row[k] = Math.min(diagonal + cost, Math.min(above, row[k - 1]) + 1);
                diagonal = above;
            }
        }
        return 1 - (double) row[b.length()] / Math.max(a.length(), b.length());
    }

    private void open(String spoken) {
        PackageManager pm = getPackageManager();
        Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        String name = clean(spoken), match = null;
        double best = 0.6;
        for (ResolveInfo app : pm.queryIntentActivities(main, 0)) {
            double sc = score(name, clean(app.loadLabel(pm).toString()));
            if (sc > best) { best = sc; match = app.activityInfo.packageName; }
        }
        if (match == null) say("App not found: " + spoken);
        else startActivity(pm.getLaunchIntentForPackage(match));
    }

    // Opens the dialer with the number filled in; you check the name and tap call.
    private void call(String spoken) {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            say("Allow the Contacts permission in phone Settings");
            return;
        }
        String name = clean(spoken), number = null, found = null;
        double best = 0.6;
        try (Cursor cur = getContentResolver().query(Phone.CONTENT_URI,
                new String[]{Phone.DISPLAY_NAME, Phone.NUMBER}, null, null, null)) {
            while (cur != null && cur.moveToNext()) {
                String full = cur.getString(0);
                if (full == null) continue;
                double sc = Math.max(score(name, clean(full)), score(name, clean(full.split(" ")[0])));
                if (sc > best) { best = sc; number = cur.getString(1); found = full; }
            }
        }
        if (number == null) say("Contact not found: " + spoken);
        else {
            say("Calling screen for " + found);
            startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + Uri.encode(number))));
        }
    }
}
