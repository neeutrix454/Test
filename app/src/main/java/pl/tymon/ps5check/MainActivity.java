package pl.tymon.ps5check;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    static final String DEFAULT_HOSTS =
            "fus01.ps5.update.playstation.net\n" +
            "feu01.ps5.update.playstation.net\n" +
            "fjp01.ps5.update.playstation.net\n" +
            "dus01.ps5.update.playstation.net\n" +
            "deu01.ps5.update.playstation.net\n" +
            "djp01.ps5.update.playstation.net\n" +
            "hus01.ps5.update.playstation.net\n" +
            "heu01.ps5.update.playstation.net\n" +
            "hjp01.ps5.update.playstation.net";

    /** Host that should be reachable - proves the phone has internet at all. */
    static final String CONTROL_HOST = "www.playstation.com";

    static final int BLOCKED = 0, OPEN = 1, NOT_EXIST = 2;

    static final int GREEN = Color.rgb(27, 125, 52);
    static final int RED = Color.rgb(198, 40, 40);
    static final int GRAY = Color.rgb(110, 110, 110);
    static final int ORANGE = Color.rgb(200, 110, 0);

    static class Result {
        final String host;
        final int status;
        final String detail;
        Result(String host, int status, String detail) {
            this.host = host;
            this.status = status;
            this.detail = detail;
        }
    }

    LinearLayout results;
    TextView summary;
    TextView warning;
    Button checkBtn;
    EditText hostsEdit;
    SharedPreferences prefs;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("ps5check", Context.MODE_PRIVATE);
        int pad = dp(16);

        ScrollView scroll = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(pad, pad, pad, pad);
        scroll.addView(col);

        TextView title = new TextView(this);
        title.setText("Blokada aktualizacji PS5");
        title.setTextSize(22);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        col.addView(title);

        TextView info = new TextView(this);
        info.setText("Telefon musi być na tym samym Wi-Fi co PS5. "
                + "Zielone = serwer zablokowany (dobrze), czerwone = PS5 nadal może się do niego połączyć.");
        info.setPadding(0, dp(6), 0, dp(10));
        col.addView(info);

        warning = new TextView(this);
        warning.setTextColor(ORANGE);
        warning.setTypeface(Typeface.DEFAULT_BOLD);
        warning.setVisibility(View.GONE);
        warning.setPadding(0, 0, 0, dp(10));
        col.addView(warning);

        checkBtn = new Button(this);
        checkBtn.setText("SPRAWDŹ");
        checkBtn.setOnClickListener(v -> runCheck());
        col.addView(checkBtn);

        summary = new TextView(this);
        summary.setTextSize(18);
        summary.setTypeface(Typeface.DEFAULT_BOLD);
        summary.setPadding(0, dp(12), 0, dp(8));
        col.addView(summary);

        results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        col.addView(results);

        TextView listLabel = new TextView(this);
        listLabel.setText("Lista serwerów (jeden na linię, możesz edytować):");
        listLabel.setTypeface(Typeface.DEFAULT_BOLD);
        listLabel.setPadding(0, dp(20), 0, dp(4));
        col.addView(listLabel);

        hostsEdit = new EditText(this);
        hostsEdit.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        hostsEdit.setSingleLine(false);
        hostsEdit.setTextSize(13);
        hostsEdit.setText(prefs.getString("hosts", DEFAULT_HOSTS));
        col.addView(hostsEdit);

        Button reset = new Button(this);
        reset.setText("Przywróć domyślną listę");
        reset.setOnClickListener(v -> hostsEdit.setText(DEFAULT_HOSTS));
        col.addView(reset);

        setContentView(scroll);
        showWarning();
    }

    int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    void showWarning() {
        String w = networkWarning();
        if (w == null) {
            warning.setVisibility(View.GONE);
        } else {
            warning.setText(w);
            warning.setVisibility(View.VISIBLE);
        }
    }

    String networkWarning() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return null;
        Network n = cm.getActiveNetwork();
        if (n == null) return "⚠ Brak połączenia z siecią.";
        StringBuilder sb = new StringBuilder();
        NetworkCapabilities caps = cm.getNetworkCapabilities(n);
        if (caps != null && !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            sb.append("⚠ Telefon nie jest na Wi-Fi – test nie sprawdza Twojego routera.\n");
        }
        if (caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) {
            sb.append("⚠ Włączony VPN – wynik może omijać router.\n");
        }
        if (Build.VERSION.SDK_INT >= 28) {
            LinkProperties lp = cm.getLinkProperties(n);
            if (lp != null && lp.isPrivateDnsActive()) {
                sb.append("⚠ Włączony „Prywatny DNS” – telefon pyta inny DNS niż router. "
                        + "Wyłącz go na czas testu (Ustawienia → Połączenia → Prywatny DNS).\n");
            }
        }
        String s = sb.toString().trim();
        return s.isEmpty() ? null : s;
    }

    static List<String> parseHosts(String text) {
        List<String> out = new ArrayList<>();
        for (String line : text.split("[\\s,;]+")) {
            String h = line.trim().toLowerCase();
            if (h.startsWith("*.")) h = h.substring(2);
            if (!h.isEmpty() && !out.contains(h)) out.add(h);
        }
        return out;
    }

    void runCheck() {
        final List<String> hosts = parseHosts(hostsEdit.getText().toString());
        prefs.edit().putString("hosts", hostsEdit.getText().toString()).apply();
        showWarning();
        results.removeAllViews();
        if (hosts.isEmpty()) {
            summary.setTextColor(GRAY);
            summary.setText("Lista serwerów jest pusta.");
            return;
        }
        checkBtn.setEnabled(false);
        summary.setTextColor(Color.DKGRAY);
        summary.setText("Sprawdzam " + hosts.size() + " serwerów…");

        final TextView controlRow = addRow("⏳ Test internetu: " + CONTROL_HOST, GRAY);
        final List<TextView> rows = new ArrayList<>();
        for (String h : hosts) rows.add(addRow("⏳ " + h, GRAY));

        new Thread(() -> {
            ExecutorService pool = Executors.newFixedThreadPool(6);
            final Result[] res = new Result[hosts.size()];
            final Result[] control = new Result[1];
            List<java.util.concurrent.Future<?>> futures = new ArrayList<>();
            futures.add(pool.submit(() -> {
                control[0] = check(CONTROL_HOST);
                runOnUiThread(() -> {
                    boolean ok = control[0].status == OPEN;
                    controlRow.setText((ok ? "✅ " : "⚠ ") + "Test internetu: " + CONTROL_HOST
                            + "\n     " + (ok ? "internet działa" : control[0].detail));
                    controlRow.setTextColor(ok ? GREEN : ORANGE);
                });
            }));
            for (int i = 0; i < hosts.size(); i++) {
                final int idx = i;
                futures.add(pool.submit(() -> {
                    res[idx] = check(hosts.get(idx));
                    runOnUiThread(() -> showResult(rows.get(idx), res[idx]));
                }));
            }
            for (java.util.concurrent.Future<?> f : futures) {
                try { f.get(); } catch (Exception ignored) { }
            }
            pool.shutdown();
            runOnUiThread(() -> finish(res, control[0]));
        }).start();
    }

    TextView addRow(String text, int color) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(color);
        t.setTextSize(14);
        t.setPadding(0, dp(4), 0, dp(4));
        results.addView(t);
        return t;
    }

    void showResult(TextView row, Result r) {
        String label;
        int color;
        if (r.status == BLOCKED) {
            label = "✅ ZABLOKOWANY";
            color = GREEN;
        } else if (r.status == OPEN) {
            label = "❌ DOSTĘPNY";
            color = RED;
        } else {
            label = "➖ NIE ISTNIEJE";
            color = GRAY;
        }
        row.setText(label + "  " + r.host + "\n     " + r.detail);
        row.setTextColor(color);
    }

    void finish(Result[] res, Result control) {
        checkBtn.setEnabled(true);
        int open = 0, blocked = 0;
        for (Result r : res) {
            if (r == null) continue;
            if (r.status == OPEN) open++;
            else if (r.status == BLOCKED) blocked++;
        }
        boolean internet = control != null && control.status == OPEN;
        if (open > 0) {
            summary.setTextColor(RED);
            summary.setText("❌ Blokada niepełna: " + open + " serwer(y) nadal dostępne.");
        } else if (!internet) {
            summary.setTextColor(ORANGE);
            summary.setText("⚠ Wszystko niedostępne, ale " + CONTROL_HOST
                    + " też nie działa – sprawdź internet, wynik niepewny.");
        } else {
            summary.setTextColor(GREEN);
            summary.setText("✅ Wszystkie serwery aktualizacji PS5 są zablokowane (" + blocked + ").");
        }
    }

    // ---------------------------------------------------------------- checks

    static Result check(String host) {
        InetAddress[] addrs;
        try {
            addrs = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            Boolean exists = publicDnsExists(host);
            if (exists != null && !exists) {
                return new Result(host, NOT_EXIST, "nie ma go też w publicznym DNS (1.1.1.1) – pomiń");
            }
            return new Result(host, BLOCKED, "router nie zwraca adresu (blokada DNS)");
        }
        List<InetAddress> real = new ArrayList<>();
        for (InetAddress a : addrs) if (!isSinkhole(a)) real.add(a);
        if (real.isEmpty()) {
            return new Result(host, BLOCKED, "DNS zwraca " + addrs[0].getHostAddress() + " (blokada DNS)");
        }
        int[] ports = {443, 80};
        for (int port : ports) {
            for (int i = 0; i < Math.min(2, real.size()); i++) {
                InetAddress a = real.get(i);
                try (Socket s = new Socket()) {
                    s.connect(new InetSocketAddress(a, port), 3000);
                    return new Result(host, OPEN, "połączono z " + a.getHostAddress() + ":" + port);
                } catch (IOException ignored) { }
            }
        }
        return new Result(host, BLOCKED,
                "adres " + real.get(0).getHostAddress() + ", ale połączenie zablokowane");
    }

    static boolean isSinkhole(InetAddress a) {
        return a.isAnyLocalAddress() || a.isLoopbackAddress()
                || a.isSiteLocalAddress() || a.isLinkLocalAddress();
    }

    /** Asks a public DNS directly. true = exists, false = NXDOMAIN, null = unknown. */
    static Boolean publicDnsExists(String host) {
        String[] servers = {"1.1.1.1", "8.8.8.8"};
        for (String server : servers) {
            try (DatagramSocket sock = new DatagramSocket()) {
                sock.setSoTimeout(2500);
                byte[] q = buildQuery(host);
                sock.send(new DatagramPacket(q, q.length, InetAddress.getByName(server), 53));
                byte[] buf = new byte[1500];
                DatagramPacket resp = new DatagramPacket(buf, buf.length);
                sock.receive(resp);
                if (resp.getLength() < 12 || buf[0] != q[0] || buf[1] != q[1]) continue;
                int rcode = buf[3] & 0x0F;
                if (rcode == 3) return false;
                if (rcode == 0) {
                    int answers = ((buf[6] & 0xFF) << 8) | (buf[7] & 0xFF);
                    return answers > 0;
                }
            } catch (Exception ignored) { }
        }
        return null;
    }

    static byte[] buildQuery(String host) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int id = new Random().nextInt(65536);
        o.write(id >> 8);
        o.write(id & 0xFF);
        o.write(0x01); o.write(0x00);              // recursion desired
        o.write(0); o.write(1);                    // 1 question
        for (int i = 0; i < 6; i++) o.write(0);    // no answer/authority/additional
        for (String label : host.split("\\.")) {
            byte[] b = label.getBytes(StandardCharsets.US_ASCII);
            o.write(b.length);
            o.write(b, 0, b.length);
        }
        o.write(0);
        o.write(0); o.write(1);                    // type A
        o.write(0); o.write(1);                    // class IN
        return o.toByteArray();
    }
}
