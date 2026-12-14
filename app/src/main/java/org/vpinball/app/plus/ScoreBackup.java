package org.vpinball.app.plus;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.CancellationSignal;
import android.view.View;
import android.widget.LinearLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Iterator;
import java.util.concurrent.Executors;

/**
 * Keeps My scores safe when the app is deleted:
 *  - always: a copy in the VPX Plus folder (Scores/my_scores.json), restored automatically on a fresh install;
 *  - optional: a copy in the cloud tied to the player's Google account (Firebase sign-in with Google), restored
 *    when they sign in again on any phone.
 */
public final class ScoreBackup {
    private ScoreBackup() {}

    static final String WEB_CLIENT_ID = "1043118213695-qmjj4jlaceevarqc2voat5ggvas8d7th.apps.googleusercontent.com";

    static SharedPreferences hs(Context c) { return HighScores.prefs(c); }

    // ------------------------------------------------------------------ all My scores as one JSON
    static JSONObject export(Context c) {
        JSONObject o = new JSONObject();
        try {
            JSONObject games = HighScores.localGames(c);
            JSONObject scores = new JSONObject();
            Iterator<String> it = games.keys();
            while (it.hasNext()) {
                String rom = it.next();
                scores.put(rom, new JSONArray(hs(c).getString("local:" + rom, "[]")));
            }
            o.put("version", 1).put("games", games).put("scores", scores);
        } catch (Exception ignored) {}
        return o;
    }

    /** Adds scores from a backup that aren't there yet (same table, score, initials and time). */
    static int merge(Context c, JSONObject o) {
        int added = 0;
        try {
            JSONObject games = o.optJSONObject("games"), scores = o.optJSONObject("scores");
            if (games == null || scores == null) return 0;
            JSONObject myGames = HighScores.localGames(c);
            SharedPreferences.Editor e = hs(c).edit();
            Iterator<String> it = scores.keys();
            while (it.hasNext()) {
                String rom = it.next();
                JSONArray mine = new JSONArray(hs(c).getString("local:" + rom, "[]"));
                JSONArray theirs = scores.optJSONArray(rom);
                if (theirs == null) continue;
                for (int i = 0; i < theirs.length(); i++) {
                    JSONObject s = theirs.optJSONObject(i);
                    if (s == null) continue;
                    boolean have = false;
                    for (int k = 0; k < mine.length(); k++) {
                        JSONObject m = mine.optJSONObject(k);
                        if (m != null && m.optLong("score") == s.optLong("score") && m.optLong("at") == s.optLong("at") && m.optString("initials").equals(s.optString("initials"))) { have = true; break; }
                    }
                    if (!have) { mine.put(s); added++; }
                }
                e.putString("local:" + rom, mine.toString());
                if (!myGames.has(rom)) myGames.put(rom, games.optString(rom, rom));
            }
            e.putString("localGames", myGames.toString()).apply();
        } catch (Exception ignored) {}
        return added;
    }

    // ------------------------------------------------------------------ file in the VPX Plus folder
    static File file(Context c) {
        File root = Vpx.root(c);
        return root == null ? null : new File(new File(root, "Scores"), "my_scores.json");
    }

    /** After a score is saved: writes the backup file and, when signed in, the cloud copy. */
    public static void changed(final Context c) {
        new Thread(new Runnable() { public void run() {
            String data = export(c).toString();
            try {
                File f = file(c);
                if (f != null) {
                    f.getParentFile().mkdirs();
                    File tmp = new File(f.getPath() + ".part");
                    FileOutputStream o = new FileOutputStream(tmp);
                    o.write(data.getBytes("UTF-8"));
                    o.close();
                    if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f); }
                }
            } catch (Exception ignored) {}
            if (signedIn(c)) { try { upload(c, data); } catch (Exception ignored) {} }
        } }, "ScoreBackup").start();
    }

    /** At start: a fresh install picks up the scores saved in the VPX Plus folder. */
    public static void restoreFromFile(final Context c) {
        if (hs(c).getBoolean("restoredFile", false)) return;
        new Thread(new Runnable() { public void run() {
            try {
                File f = file(c);
                if (f != null && f.isFile()) merge(c, new JSONObject(new String(RomCheck.readAll(new java.io.FileInputStream(f)), "UTF-8")));
                hs(c).edit().putBoolean("restoredFile", true).apply();
            } catch (Exception ignored) {}
        } }, "ScoreRestore").start();
    }

    // ------------------------------------------------------------------ Google account (cloud copy)
    public static boolean signedIn(Context c) { return hs(c).getString("fbRefresh", null) != null; }
    static String email(Context c) { return hs(c).getString("fbEmail", ""); }

    /** Asks once (after the first submitted score) whether to back up with Google. */
    public static void offerOnce(final Activity a) {
        if (signedIn(a) || hs(a).getBoolean("backupOffered", false) || !HighScores.worldReady(a)) return;
        hs(a).edit().putBoolean("backupOffered", true).apply();
        Ui.popup(a, "Back up your scores with Google?",
                "Your scores are already kept in the VPX Plus folder. Sign in with Google to also keep them in the cloud, "
                        + "so they come back even if the app and its folder are deleted, or on a new device. Only your scores are stored.",
                null, "Sign in with Google", new Runnable() { public void run() { signIn(a, null); } }, "Not now", null);
    }

    /** The Settings row: sign in / out, with what it does. */
    public static View settingsRow(final Activity a) { return settingsRow(a, 4); }

    /** tab: the library tab to show again after signing in or out. */
    public static View settingsRow(final Activity a, final int tab) {
        LinearLayout r = new LinearLayout(a);
        r.setOrientation(LinearLayout.VERTICAL);
        r.setPadding(0, Ui.px(a, 10), 0, Ui.px(a, 10));
        r.addView(Ui.text(a, signedIn(a) ? "Google account: connected" : "Google account: not connected", 16, Ui.INK, false));
        r.addView(Ui.text(a, signedIn(a) ? "Signed in as " + email(a) + ". Your scores are backed up in the cloud." : "Sign in to back up your scores in the cloud. They're always kept in the VPX Plus folder too.", 13, Ui.MUTE, false));
        r.addView(Ui.button(a, signedIn(a) ? "Sign out" : "Sign in with Google", !signedIn(a), new Runnable() { public void run() {
            if (signedIn(a)) {
                hs(a).edit().remove("fbRefresh").remove("fbUid").remove("fbEmail").apply();
                Ui.toast(a, "Signed out. Your scores stay on this device.");
                if (a instanceof HomeActivity) ((HomeActivity) a).show(tab);
            } else signIn(a, new Runnable() { public void run() { if (a instanceof HomeActivity) ((HomeActivity) a).show(tab); } });
        } }), Ui.fullWidth(a, 8));
        return r;
    }

    /** Google sign-in (Android's account picker), then the cloud copy is merged in and updated. */
    public static void signIn(final Activity a, final Runnable after) {
        try {
            com.google.android.libraries.identity.googleid.GetGoogleIdOption opt = new com.google.android.libraries.identity.googleid.GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(false)
                    .setServerClientId(WEB_CLIENT_ID)
                    .setAutoSelectEnabled(false)
                    .build();
            androidx.credentials.GetCredentialRequest req = new androidx.credentials.GetCredentialRequest.Builder().addCredentialOption(opt).build();
            androidx.credentials.CredentialManager cm = androidx.credentials.CredentialManager.create(a);
            cm.getCredentialAsync(a, req, new CancellationSignal(), Executors.newSingleThreadExecutor(),
                    new androidx.credentials.CredentialManagerCallback<androidx.credentials.GetCredentialResponse, androidx.credentials.exceptions.GetCredentialException>() {
                        public void onResult(androidx.credentials.GetCredentialResponse r) {
                            try {
                                androidx.credentials.Credential cr = r.getCredential();
                                if (!(cr instanceof androidx.credentials.CustomCredential)) throw new Exception("not a Google account");
                                String idToken = com.google.android.libraries.identity.googleid.GoogleIdTokenCredential.createFrom(cr.getData()).getIdToken();
                                firebaseSignIn(a, idToken);
                                final int added = pullAndMerge(a);
                                changed(a);
                                a.runOnUiThread(new Runnable() { public void run() {
                                    Ui.toast(a, "Backup on" + (added > 0 ? ": " + added + " scores restored" : ""));
                                    if (after != null) after.run();
                                } });
                            } catch (final Exception e) {
                                a.runOnUiThread(new Runnable() { public void run() { Ui.popup(a, "Couldn't sign in", String.valueOf(e.getMessage()), null, "OK", null); } });
                            }
                        }
                        public void onError(final androidx.credentials.exceptions.GetCredentialException e) {
                            a.runOnUiThread(new Runnable() { public void run() {
                                if (!(e instanceof androidx.credentials.exceptions.GetCredentialCancellationException))
                                    Ui.popup(a, "Couldn't sign in", "Google sign-in didn't work: " + e.getMessage(), null, "OK", null);
                            } });
                        }
                    });
        } catch (Throwable t) {
            Ui.popup(a, "Couldn't sign in", "Google sign-in isn't available on this device.", null, "OK", null);
        }
    }

    static String apiKey(Context c) { return HighScores.firebase(c).optString("apiKey"); }

    /** Exchanges the Google token for a Firebase account. */
    static void firebaseSignIn(Context c, String googleIdToken) throws Exception {
        JSONObject body = new JSONObject()
                .put("postBody", "id_token=" + googleIdToken + "&providerId=google.com")
                .put("requestUri", "http://localhost")
                .put("returnIdpCredential", true)
                .put("returnSecureToken", true);
        JSONObject r = new JSONObject(HighScores.http("POST", "https://identitytoolkit.googleapis.com/v1/accounts:signInWithIdp?key=" + apiKey(c), body.toString()));
        hs(c).edit().putString("fbRefresh", r.getString("refreshToken")).putString("fbUid", r.getString("localId"))
                .putString("fbEmail", r.optString("email", "")).apply();
        idToken = r.getString("idToken");
        idTokenAt = System.currentTimeMillis();
    }

    private static String idToken;
    private static long idTokenAt;

    static synchronized String token(Context c) throws Exception {
        if (idToken != null && System.currentTimeMillis() - idTokenAt < 50 * 60 * 1000) return idToken;
        java.net.HttpURLConnection h = (java.net.HttpURLConnection) new java.net.URL("https://securetoken.googleapis.com/v1/token?key=" + apiKey(c)).openConnection();
        h.setRequestMethod("POST");
        h.setDoOutput(true);
        h.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        h.getOutputStream().write(("grant_type=refresh_token&refresh_token=" + java.net.URLEncoder.encode(hs(c).getString("fbRefresh", ""), "UTF-8")).getBytes("UTF-8"));
        if (h.getResponseCode() >= 400) throw new Exception("sign-in expired; sign in again");
        JSONObject r = new JSONObject(new String(RomCheck.readAll(h.getInputStream()), "UTF-8"));
        idToken = r.getString("id_token");
        idTokenAt = System.currentTimeMillis();
        return idToken;
    }

    static String docUrl(Context c) {
        return HighScores.base(c) + "/backups/" + hs(c).getString("fbUid", "x");
    }

    static String authed(Context c, String method, String url, String body) throws Exception {
        java.net.HttpURLConnection h = (java.net.HttpURLConnection) new java.net.URL(url).openConnection();
        h.setConnectTimeout(10000);
        h.setReadTimeout(20000);
        h.setRequestMethod(method.equals("PATCH") ? "POST" : method);
        if (method.equals("PATCH")) h.setRequestProperty("X-HTTP-Method-Override", "PATCH");
        h.setRequestProperty("Authorization", "Bearer " + token(c));
        h.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        if (body != null) { h.setDoOutput(true); h.getOutputStream().write(body.getBytes("UTF-8")); }
        int code = h.getResponseCode();
        if (code == 404) return null;
        java.io.InputStream in = code < 400 ? h.getInputStream() : h.getErrorStream();
        String r = in == null ? "" : new String(RomCheck.readAll(in), "UTF-8");
        if (code >= 400) throw new Exception("backup refused (" + code + ")");
        return r;
    }

    static void upload(Context c, String data) throws Exception {
        JSONObject doc = new JSONObject().put("fields", new JSONObject()
                .put("data", new JSONObject().put("stringValue", data))
                .put("email", new JSONObject().put("stringValue", email(c))));
        authed(c, "PATCH", docUrl(c) + "?key=" + apiKey(c), doc.toString());
    }

    /** Merges the cloud copy into My scores. Returns how many scores were added. */
    static int pullAndMerge(Context c) throws Exception {
        String r = authed(c, "GET", docUrl(c) + "?key=" + apiKey(c), null);
        if (r == null) return 0;
        JSONObject f = new JSONObject(r).optJSONObject("fields");
        String data = HighScores.str(f, "data");
        return data.length() == 0 ? 0 : merge(c, new JSONObject(data));
    }
}
