
package com.zafiro.lianzhao;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    static final String GAMES_DIR = "/data/data/com.oplus.games/files";
    static final String SDCARD_DIR = "/sdcard/备份/ai/连招方案备份";
    static final String NS = "nsenter -t 1 -m -- ";
    static final Pattern NAME_RE = Pattern.compile("^skill[A-Za-z0-9]*_[A-Za-z0-9_.]+$");
    /** 新版「游戏指令」的命名：A_<包名>、B_<包名>、C_<包名>，内容为 JSON */
    static final Pattern NAME_JSON = Pattern.compile("^[ABC]_[A-Za-z0-9_.]+$");

    int BG, CARD, CARD2, LINE, ACC, TXT, SUB, CVBG, GRID, SELROW, INPUTBG, BORDER2,
            HINT, BARFG, ROWBORDER, IDXDOT, IDXFG;
    android.content.SharedPreferences sp;
    int themeMode = 0; // 0 跟随系统 1 深色 2 浅色

    final Handler ui = new Handler(Looper.getMainLooper());

    final ArrayList<String> names = new ArrayList<String>();
    final ArrayList<int[]> steps = new ArrayList<int[]>();
    final ArrayList<String> hist = new ArrayList<String>();
    final ArrayList<String> fut = new ArrayList<String>();

    String cur = null, pkg = "";
    String curFmt = "csv";
    int sel = -1;
    boolean dirty = false, binding = false;
    int vw = 1200, vh = 800;
    boolean showNum = true, showLine = true;
    boolean rootOk = false;
    float btnScale = 1.0f;
    float scaleDefault = 1.0f;
    final java.util.HashMap<String, Float> scaleMap = new java.util.HashMap<String, Float>();
    static final String SCALE_FILE = "lz_button_scale.txt";

    CanvasView cv;
    LinearLayout listBox;
    TextView metaL, metaR, fileBtn, tScaleChip;
    EditText ew, eh;
    boolean draggingSame = false;

    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        rebuild();
    }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        sp = getSharedPreferences("lz", 0);
        themeMode = sp.getInt("theme", 0);
        applyPalette();
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        setContentView(buildUi());
        refreshHeader();
        new Thread(new Runnable() {
            public void run() {
                final String id = sh("id", null);
                final boolean ok = id != null && id.contains("uid=0");
                final ArrayList<String> fs = ok ? listFiles() : new ArrayList<String>();
                ui.post(new Runnable() {
                    public void run() {
                        rootOk = ok;
                        if (ok) loadButtonScale();
                        if (!ok) {
                            toast("未获得 root 权限，无法读写连招文件");
                            metaL.setText("root 未授权");
                            return;
                        }
                        names.clear();
                        names.addAll(fs);
                        if (names.isEmpty()) {
                            metaL.setText("没有找到连招文件：" + debugInfo());
                            return;
                        }
                        open(names.get(0));
                    }
                });
            }
        }).start();
    }

    /* ================= root ================= */

    static class Res {
        int code; String out;
        Res(int c, String o) { code = c; out = o; }
    }

    Res exec(String cmd, String stdin) {
        try {
            ProcessBuilder pb = new ProcessBuilder("su", "-c", cmd);
            pb.redirectErrorStream(true);
            Process p = pb.start();
            if (stdin != null) {
                OutputStream os = p.getOutputStream();
                os.write(stdin.getBytes("UTF-8"));
                os.flush();
                os.close();
            }
            ByteArrayOutputStream bo = new ByteArrayOutputStream();
            InputStream is = p.getInputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) > 0) bo.write(buf, 0, n);
            int code = p.waitFor();
            return new Res(code, bo.toString("UTF-8"));
        } catch (Exception e) {
            return new Res(-1, "ERR:" + e.getMessage());
        }
    }

    String sh(String cmd, String stdin) {
        Res r = exec(cmd, stdin);
        return r.code == 0 ? r.out : null;
    }

    ArrayList<String> listFiles() {
        ArrayList<String> out = new ArrayList<String>();
        String s = sh(NS + "ls '" + GAMES_DIR + "' 2>/dev/null", null);
        if (s == null) return out;
        String[] lines = s.split("\n");
        for (int i = 0; i < lines.length; i++) {
            String n = lines[i].trim();
            if (n.length() > 0 && (NAME_RE.matcher(n).matches() || NAME_JSON.matcher(n).matches())) out.add(n);
        }
        Collections.sort(out);
        return out;
    }

    String readFile(String name) {
        return sh(NS + "cat '" + GAMES_DIR + "/" + name + "'", null);
    }

    String debugInfo() {
        String a = sh(NS + "ls '" + GAMES_DIR + "' 2>&1 | head -3", null);
        String b = sh("id 2>&1", null);
        return "[" + (a == null ? "null" : a.trim()) + "] [" + (b == null ? "null" : b.trim()) + "]";
    }

    String statMeta(String name) {
        String s = sh(NS + "stat -c %u:%g:%a '" + GAMES_DIR + "/" + name + "'", null);
        return s == null ? null : s.trim();
    }

    boolean writeFile(String name, String content, String meta) {
        String path = GAMES_DIR + "/" + name;
        StringBuilder inner = new StringBuilder();
        inner.append("cat > ").append(path);
        if (meta != null && meta.length() > 0) {
            String[] parts = meta.split(":");
            if (parts.length >= 3) {
                inner.append(" && chmod ").append(parts[2]).append(" ").append(path);
                inner.append(" && chown ").append(parts[0]).append(":").append(parts[1])
                     .append(" ").append(path);
            }
        }
        String cmd = NS + "sh -c '" + inner.toString() + "'";
        Res r = exec(cmd, content);
        return r.code == 0;
    }

    String fmtScale(float f) {
        String t = String.valueOf(f);
        if (t.endsWith(".0")) t = t.substring(0, t.length() - 2);
        return t;
    }

    String curId() {
        if (cur == null) return "";
        int i = cur.indexOf('_');
        return i > 0 ? cur.substring(0, i) : cur;
    }

    float scaleOf(String id) {
        Float v = scaleMap.get(id);
        return v == null ? scaleDefault : v.floatValue();
    }

    void updateScaleChip() {
        btnScale = scaleOf(curId());
        if (tScaleChip != null) tScaleChip.setText("按钮" + curId() + "=" + fmtScale(btnScale));
    }

    void loadButtonScale() {
        scaleMap.clear();
        scaleDefault = 1f;
        String raw = sh(NS + "cat '" + GAMES_DIR + "/" + SCALE_FILE + "' 2>/dev/null", null);
        if (raw != null) {
            String[] lines = raw.split("\n");
            for (int i = 0; i < lines.length; i++) {
                String ln = lines[i].trim();
                if (ln.length() == 0) continue;
                int eq = ln.indexOf('=');
                try {
                    if (eq < 0) {
                        scaleDefault = Float.parseFloat(ln);
                    } else {
                        String k = ln.substring(0, eq).trim();
                        float v = Float.parseFloat(ln.substring(eq + 1).trim());
                        if ("default".equals(k)) scaleDefault = v;
                        else scaleMap.put(k, v);
                    }
                } catch (Exception e) { }
            }
        }
        updateScaleChip();
    }

    void saveButtonScale(float f) {
        String id = curId();
        if (id.length() > 0) scaleMap.put(id, f);
        StringBuilder body = new StringBuilder();
        body.append("default=").append(fmtScale(scaleDefault)).append("\n");
        java.util.Iterator<String> it = scaleMap.keySet().iterator();
        while (it.hasNext()) {
            String k = it.next();
            body.append(k).append("=").append(fmtScale(scaleMap.get(k))).append("\n");
        }
        String meta = sh(NS + "stat -c %u:%g '" + GAMES_DIR + "'", null);
        String path = GAMES_DIR + "/" + SCALE_FILE;
        StringBuilder inner = new StringBuilder();
        inner.append("cat > '").append(path).append("'");
        if (meta != null) {
            String[] parts = meta.trim().split(":");
            if (parts.length >= 2) {
                inner.append(" && chmod 644 '").append(path).append("'");
                inner.append(" && chown ").append(parts[0]).append(":").append(parts[1]).append(" '")
                        .append(path).append("'");
            }
        }
        exec(NS + "sh -c \"" + inner.toString() + "\"", body.toString());
    }

    boolean saveScaleFromInput(EditText in) {
        try {
            float f = Float.parseFloat(in.getText().toString().trim());
            if (f < 0.5f) f = 0.5f;
            if (f > 3f) f = 3f;
            btnScale = f;
            saveButtonScale(f);
            updateScaleChip();
            toast("已保存");
            return true;
        } catch (Exception e) {
            toast("请输入 0.5 ~ 3.0 的数字");
            return false;
        }
    }

    void killAssistant() {
        new Thread(new Runnable() {
            public void run() {
                sh("am force-stop com.oplus.games", null);
            }
        }).start();
    }

    /* ================= 解析 ================= */


    static boolean isJsonName(String name) { return NAME_JSON.matcher(name).matches(); }

    /** JSON(游戏指令) -> 内部七字段：[类型one-hot*3][x][y][delay][触点] */
    static ArrayList<int[]> parseJson(String raw) {
        ArrayList<int[]> out = new ArrayList<int[]>();
        if (raw == null) return out;
        int i = 0;
        while (true) {
            int a = raw.indexOf('{', i);
            if (a < 0) break;
            int b = raw.indexOf('}', a);
            if (b < 0) break;
            String obj = raw.substring(a, b + 1);
            int act = jsonInt(obj, "actionType", -1);
            int dly = jsonInt(obj, "delay", 0);
            int pid = jsonInt(obj, "pointerId", 0);
            float px = jsonFloat(obj, "posX", 0f);
            float py = jsonFloat(obj, "posY", 0f);
            if (act >= 0) {
                int[] st = new int[7];
                int idx = act == 0 ? 0 : (act == 2 ? 1 : 2);   // JSON:0下 2移 1抬 -> 内部 0下 1移 2抬
                st[idx] = 1;
                st[3] = Math.round(px);
                st[4] = Math.round(py);
                st[5] = dly;
                st[6] = pid;
                out.add(st);
            }
            i = b + 1;
        }
        return out;
    }

    static int jsonInt(String obj, String key, int def) {
        try {
            int k = obj.indexOf("\"" + key + "\"");
            if (k < 0) return def;
            int c = obj.indexOf(':', k);
            int e = c + 1;
            while (e < obj.length() && (Character.isDigit(obj.charAt(e)) || obj.charAt(e) == '-')) e++;
            return Integer.parseInt(obj.substring(c + 1, e).trim());
        } catch (Throwable t) { return def; }
    }

    static float jsonFloat(String obj, String key, float def) {
        try {
            int k = obj.indexOf("\"" + key + "\"");
            if (k < 0) return def;
            int c = obj.indexOf(':', k);
            int e = c + 1;
            while (e < obj.length()) {
                char ch = obj.charAt(e);
                if (Character.isDigit(ch) || ch == '-' || ch == '.') e++; else break;
            }
            return Float.parseFloat(obj.substring(c + 1, e).trim());
        } catch (Throwable t) { return def; }
    }

    /** 内部七字段 -> JSON */
    static String dumpJson(List<int[]> list) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < list.size(); i++) {
            int[] st = list.get(i);
            int action = st[0] == 1 ? 0 : (st[1] == 1 ? 2 : 1);   // 内部 0下 1移 2抬 -> JSON 0下 2移 1抬
            if (i > 0) sb.append(',');
            sb.append("{\"actionType\":").append(action)
              .append(",\"delay\":").append(st[5])
              .append(",\"pointerId\":").append(st[6])
              .append(",\"posX\":").append((float) st[3])
              .append(",\"posY\":").append((float) st[4])
              .append('}');
        }
        sb.append(']');
        return sb.toString();
    }

    static ArrayList<int[]> parse(String raw) {
        ArrayList<int[]> out = new ArrayList<int[]>();
        if (raw == null) return out;
        String s = raw.replace("\r", "").replace("\n", "");
        String[] chunks = s.split(";");
        for (int i = 0; i < chunks.length; i++) {
            String c = chunks[i].trim();
            if (c.length() == 0) continue;
            String[] f = c.split(",");
            int[] st = new int[f.length];
            for (int k = 0; k < f.length; k++) {
                try { st[k] = Integer.parseInt(f[k].trim()); } catch (Exception e) { st[k] = 0; }
            }
            out.add(st);
        }
        return out;
    }

    static String dump(List<int[]> list) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            int[] st = list.get(i);
            for (int k = 0; k < st.length; k++) {
                if (k > 0) sb.append(',');
                sb.append(st[k]);
            }
            sb.append(';');
        }
        return sb.toString();
    }

    static String validate(List<int[]> list) {
        if (list.isEmpty()) return "至少要保留一个步骤";
        for (int i = 0; i < list.size(); i++) {
            int[] st = list.get(i);
            if (st.length != 7) return "第 " + (i + 1) + " 步字段数应为 7，实际 " + st.length;
            for (int k = 0; k < 7; k++) if (st[k] < 0) return "第 " + (i + 1) + " 步含负数";
            if (!(st[0] + st[1] + st[2] == 1)) return "第 " + (i + 1) + " 步前三位必须只有一个是 1";
            // 第 7 位是分组索引，允许任意非负整数
        }
        return null;
    }

    static int typeOf(int[] st) {
        for (int i = 0; i < 3; i++) if (st[i] == 1) return i;
        return -1;
    }

    static void setType(int[] st, int k) {
        st[0] = 0; st[1] = 0; st[2] = 0; st[k] = 1;
    }

    /* ================= 结构操作 ================= */

    void snapshot() {
        hist.add(dump(steps));
        if (hist.size() > 120) hist.remove(0);
        fut.clear();
    }

    void markDirty() {
        dirty = true;
        metaR.setText("● 未保存");
    }

    void markClean() {
        dirty = false;
        metaR.setText("已保存");
    }

    void open(final String name) {
        metaL.setText("读取中…");
        new Thread(new Runnable() {
            public void run() {
                final String raw = readFile(name);
                ui.post(new Runnable() {
                    public void run() {
                        if (raw == null) { toast("读取失败，检查 root 授权"); return; }
                        cur = name;
                        curFmt = isJsonName(name) ? "json" : "csv";
                        ArrayList<int[]> st = isJsonName(name) ? parseJson(raw) : parse(raw);
                        steps.clear();
                        steps.addAll(st);
                        hist.clear(); fut.clear();
                        sel = -1;
                        pkg = pkgOf(name);
                        updateScaleChip();
                        autoFit();
                        ew.setText(String.valueOf(vw));
                        eh.setText(String.valueOf(vh));
                        fileBtn.setText(shortName(name));
                        markClean();
                        rebuildList();
                        cv.invalidate();
                        metaL.setText(pkg + " · " + steps.size() + " 步 · " + ("json".equals(curFmt) ? "指令(JSON)" : "连招(CSV)"));
                    }
                });
            }
        }).start();
    }

    static String pkgOf(String n) {
        int i = n.indexOf('_');
        return i > 0 ? n.substring(i + 1) : n;
    }

    static String shortName(String n) {
        int i = n.indexOf('_');
        return i > 0 ? n.substring(i + 1) : n;
    }

    void autoFit() {
        int mx = 100, my = 100;
        for (int i = 0; i < steps.size(); i++) {
            int[] st = steps.get(i);
            if (st.length > 4) {
                mx = Math.max(mx, st[3]);
                my = Math.max(my, st[4]);
            }
        }
        vw = Math.max(400, ((mx + 60 + 49) / 50) * 50);
        vh = Math.max(300, ((my + 60 + 49) / 50) * 50);
    }

    /* ================= 界面 ================= */

    boolean isDark() {
        if (themeMode == 1) return true;
        if (themeMode == 2) return false;
        int m = getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK;
        return m == android.content.res.Configuration.UI_MODE_NIGHT_YES;
    }

    void applyPalette() {
        if (isDark()) {
            BG = 0xFF0F1115; CARD = 0xFF171A21; CARD2 = 0xFF20242E; LINE = 0xFF2E3440;
            ACC = 0xFF2F6DF6; TXT = 0xFFE8EAEF; SUB = 0xFF8B93A5;
            CVBG = 0xFF0B0D11; GRID = 0xFF1B2029; SELROW = 0xFF18203A;
            INPUTBG = 0xFF0F1115; BORDER2 = 0xFF2B3140; HINT = 0xFF5D6678;
            BARFG = 0xFFDFE3EA; ROWBORDER = 0xFF232833;
            IDXDOT = 0xFF262B36; IDXFG = 0xFFCFD6E4;
        } else {
            BG = 0xFFF4F6FA; CARD = 0xFFFFFFFF; CARD2 = 0xFFEAEDF3; LINE = 0xFFDFE3EB;
            ACC = 0xFF2F6DF6; TXT = 0xFF151A22; SUB = 0xFF6B7383;
            CVBG = 0xFFFBFCFE; GRID = 0xFFE5E9F1; SELROW = 0xFFE8F0FF;
            INPUTBG = 0xFFF7F8FC; BORDER2 = 0xFFD5DAE4; HINT = 0xFF9AA3B2;
            BARFG = 0xFF2A3140; ROWBORDER = 0xFFE2E6ED;
            IDXDOT = 0xFFE4E8EF; IDXFG = 0xFF3A4150;
        }
        getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(BG));
    }

    AlertDialog.Builder db() {
        int t = isDark() ? android.R.style.Theme_Material_Dialog_Alert
                : android.R.style.Theme_Material_Light_Dialog_Alert;
        return new AlertDialog.Builder(this, t);
    }

    void showThemeDialog() {
        final String[] items = {"跟随系统", "深色", "浅色"};
        db().setTitle("外观").setSingleChoiceItems(items, themeMode,
                new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        d.dismiss();
                        if (themeMode == w) return;
                        themeMode = w;
                        sp.edit().putInt("theme", w).apply();
                        rebuild();
                    }
                }).setNegativeButton("取消", null).show();
    }

    void rebuild() {
        applyPalette();
        setContentView(buildUi());
        refreshHeader();
        rebuildList();
        if (cv != null) cv.invalidate();
    }

    void refreshHeader() {
        if (cv == null) return;
        fileBtn.setText(cur == null ? "选择文件" : shortName(cur));
        if (cur != null) {
            metaL.setText(pkg + " · " + steps.size() + " 步");
            metaR.setText(dirty ? "● 未保存" : "已保存");
        }
    }

    int dp(float v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    int statusBarHeight() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : dp(24);
    }

    GradientDrawable box(int fill, int stroke, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(radius);
        if (stroke != 0) g.setStroke(1, stroke);
        return g;
    }

    View buildUi() {
        boolean land = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(0, statusBarHeight(), 0, 0);

        root.addView(topBar(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(metaRow(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        cv = new CanvasView(this);
        cv.setBackground(box(CVBG, LINE, dp(14)));

        if (!land) {
            int screenH = getResources().getDisplayMetrics().heightPixels;
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, (int) (screenH * 0.34f));
            cp.leftMargin = dp(10);
            cp.rightMargin = dp(10);
            root.addView(cv, cp);
            root.addView(toolRow(), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            root.addView(listPane(), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        } else {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);

            LinearLayout left = new LinearLayout(this);
            left.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
            cp.leftMargin = dp(10);
            cp.rightMargin = dp(6);
            left.addView(cv, cp);
            left.addView(toolRow(), new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            row.addView(left, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1.05f));

            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            rp.leftMargin = dp(4);
            rp.rightMargin = dp(10);
            row.addView(listPane(), rp);

            root.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        }

        root.addView(bottomBar(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return root;
    }

    View topBar() {
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(12), dp(8), dp(12), dp(6));

        TextView title = new TextView(this);
        title.setText("连招编辑器");
        title.setTextColor(TXT);
        title.setTextSize(16);
        title.getPaint().setFakeBoldText(true);
        top.addView(title);

        fileBtn = new TextView(this);
        fileBtn.setText("选择文件");
        fileBtn.setTextColor(SUB);
        fileBtn.setTextSize(12);
        fileBtn.setSingleLine(true);
        fileBtn.setPadding(dp(10), dp(6), dp(10), dp(6));
        fileBtn.setBackground(box(CARD2, LINE, dp(9)));
        LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        fp.leftMargin = dp(8);
        top.addView(fileBtn, fp);
        fileBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { chooseFile(); }
        });

        TextView themeBtn = new TextView(this);
        themeBtn.setText("◐");
        themeBtn.setTextSize(15);
        themeBtn.setGravity(Gravity.CENTER);
        themeBtn.setTextColor(TXT);
        themeBtn.setBackground(box(CARD2, LINE, dp(9)));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(dp(38), dp(34));
        tp.leftMargin = dp(8);
        top.addView(themeBtn, tp);
        themeBtn.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { showThemeDialog(); }
        });

        Button save = new Button(this);
        save.setText("保存");
        save.setTextSize(13);
        save.setTextColor(Color.WHITE);
        save.setBackground(box(ACC, 0, dp(9)));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.leftMargin = dp(8);
        top.addView(save, sp);
        save.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { doSave(); }
        });
        return top;
    }

    View metaRow() {
        LinearLayout meta = new LinearLayout(this);
        meta.setOrientation(LinearLayout.HORIZONTAL);
        meta.setPadding(dp(14), 0, dp(14), dp(6));
        metaL = new TextView(this);
        metaL.setTextColor(SUB);
        metaL.setTextSize(11);
        metaR = new TextView(this);
        metaR.setTextColor(SUB);
        metaR.setTextSize(11);
        meta.addView(metaL, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        meta.addView(metaR);
        return meta;
    }

    View toolRow() {
        LinearLayout tools = new LinearLayout(this);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        tools.setPadding(dp(12), dp(6), dp(12), dp(4));

        TextView lw = small("宽");
        ew = numEdit();
        ew.setText(String.valueOf(vw));
        TextView lh = small("高");
        eh = numEdit();
        eh.setText(String.valueOf(vh));
        tools.addView(lw);
        tools.addView(ew);
        tools.addView(lh);
        tools.addView(eh);

        final TextView tNum = chip("序号", showNum);
        final TextView tLine = chip("连线", showLine);
        tNum.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                showNum = !showNum;
                tNum.setBackground(box(showNum ? ACC : CARD2, showNum ? ACC : LINE, dp(8)));
                tNum.setTextColor(showNum ? Color.WHITE : SUB);
                cv.invalidate();
            }
        });
        tLine.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                showLine = !showLine;
                tLine.setBackground(box(showLine ? ACC : CARD2, showLine ? ACC : LINE, dp(8)));
                tLine.setTextColor(showLine ? Color.WHITE : SUB);
                cv.invalidate();
            }
        });
        TextView fit = chip("自适应", false);
        fit.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                autoFit();
                ew.setText(String.valueOf(vw));
                eh.setText(String.valueOf(vh));
                cv.invalidate();
            }
        });
        tools.addView(tNum);
        tools.addView(tLine);
        tools.addView(fit);
        tScaleChip = chip("按钮" + fmtScale(btnScale), false);
        tScaleChip.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                final EditText in = new EditText(MainActivity.this);
                in.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
                in.setText(String.valueOf(btnScale));
                in.setSelection(in.getText().length());
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("指令 " + (curId().length() == 0 ? "按钮" : curId()) + " 放大倍数（0.5 ~ 3.0）")
                        .setMessage("修改后需重新打开游戏助手才生效")
                        .setView(in)
                        .setPositiveButton("保存", new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) {
                                saveScaleFromInput(in);
                            }
                        })
                        .setNeutralButton("保存并结束助手", new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface d, int w) {
                                if (saveScaleFromInput(in)) {
                                    killAssistant();
                                    toast("已保存，游戏助手已结束，重进游戏即可生效");
                                }
                            }
                        })
                        .setNegativeButton("取消", null)
                        .show();
            }
        });
        tools.addView(tScaleChip);


        View.OnFocusChangeListener fcl = new View.OnFocusChangeListener() {
            public void onFocusChange(View v, boolean has) {
                if (has) return;
                try {
                    vw = Math.max(100, Integer.parseInt(ew.getText().toString().trim()));
                    vh = Math.max(100, Integer.parseInt(eh.getText().toString().trim()));
                    cv.invalidate();
                } catch (Exception e) { }
            }
        };
        ew.setOnFocusChangeListener(fcl);
        eh.setOnFocusChangeListener(fcl);

        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(tools);
        return hs;
    }

    View listHead() {
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        h.setPadding(dp(18), dp(3), dp(18), dp(4));

        h.addView(headCell("序号"), new LinearLayout.LayoutParams(dp(26),
                ViewGroup.LayoutParams.WRAP_CONTENT));

        h.addView(headCell("动作"), new LinearLayout.LayoutParams(dp(84),
                ViewGroup.LayoutParams.WRAP_CONTENT));

        String[] subs = {"X", "Y", "延迟", "触点"};
        for (int i = 0; i < 4; i++) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.leftMargin = dp(i == 0 ? 9 : 3);
            h.addView(headCell(subs[i]), lp);
        }

        h.addView(headCell("操作"), new LinearLayout.LayoutParams(dp(113),
                ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.addView(h, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        View line = new View(this);
        line.setBackgroundColor(LINE);
        wrap.addView(line, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));
        return wrap;
    }

    TextView headCell(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(10);
        t.setTextColor(SUB);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        return t;
    }

    View listPane() {
        LinearLayout pane = new LinearLayout(this);
        pane.setOrientation(LinearLayout.VERTICAL);
        pane.addView(listHead(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        pane.addView(listScroll(), new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return pane;
    }

    View listScroll() {
        ScrollView sv = new ScrollView(this);
        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        listBox.setPadding(dp(10), dp(8), dp(10), dp(10));
        sv.addView(listBox, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return sv;
    }

    View bottomBar() {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setPadding(dp(10), dp(6), dp(10), dp(8));
        bar.setBackgroundColor(CARD);
        bar.addView(barBtn("＋插入", new Runnable() { public void run() { insertStep(); } }), barLp());
        bar.addView(barBtn("↶撤销", new Runnable() { public void run() { undo(); } }), barLp());
        bar.addView(barBtn("↷重做", new Runnable() { public void run() { redo(); } }), barLp());
        bar.addView(barBtn("⟳重载", new Runnable() { public void run() { reload(); } }), barLp());
        bar.addView(barBtn("备份", new Runnable() { public void run() { showBackups(); } }), barLp());
        bar.addView(barBtn("原文", new Runnable() { public void run() { showRaw(); } }), barLp());
        return bar;
    }

    LinearLayout.LayoutParams barLp() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        p.rightMargin = dp(4);
        return p;
    }

    TextView small(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(SUB);
        t.setTextSize(11);
        t.setPadding(dp(2), 0, dp(4), 0);
        return t;
    }

    TextView chip(String s, boolean on) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(12);
        t.setTextColor(on ? Color.WHITE : SUB);
        t.setPadding(dp(9), dp(5), dp(9), dp(5));
        t.setBackground(box(on ? ACC : CARD2, on ? ACC : LINE, dp(8)));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        p.leftMargin = dp(6);
        t.setLayoutParams(p);
        return t;
    }

    EditText numEdit() {
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setTextSize(12);
        e.setTextColor(TXT);
        e.setBackground(box(CARD2, LINE, dp(8)));
        e.setPadding(dp(6), dp(2), dp(6), dp(2));
        e.setSingleLine(true);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(58),
                ViewGroup.LayoutParams.WRAP_CONTENT);
        e.setLayoutParams(p);
        return e;
    }

    TextView barBtn(String s, final Runnable r) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(12);
        t.setTextColor(BARFG);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(4), dp(8), dp(4), dp(8));
        t.setBackground(box(CARD2, LINE, dp(9)));
        t.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) { r.run(); }
        });
        return t;
    }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    /* ================= 列表 ================= */

    void rebuildList() {
        listBox.removeAllViews();
        for (int i = 0; i < steps.size(); i++) listBox.addView(buildRow(i));
        metaL.setText(pkg + " · " + steps.size() + " 步 · " + ("json".equals(curFmt) ? "指令(JSON)" : "连招(CSV)"));
    }

    View buildRow(final int i) {
        final int[] st = steps.get(i);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(8), dp(7), dp(8), dp(7));
        row.setBackground(box(i == sel ? SELROW : CARD, i == sel ? ACC : ROWBORDER, dp(11)));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rp.bottomMargin = dp(6);
        row.setLayoutParams(rp);

        TextView idx = new TextView(this);
        idx.setText(String.valueOf(i + 1));
        idx.setTextSize(12);
        idx.setGravity(Gravity.CENTER);
        idx.setTextColor(i == sel ? Color.WHITE : IDXFG);
        GradientDrawable dot = new GradientDrawable();
        dot.setShape(GradientDrawable.OVAL);
        dot.setColor(i == sel ? ACC : IDXDOT);
        idx.setBackground(dot);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(26), dp(26));
        row.addView(idx, ip);

        int ti = typeOf(st);
        String[] ab = {"下", "移", "抬"};
        for (int k = 0; k < 3; k++) {
            TextView tb = new TextView(this);
            tb.setText(ab[k]);
            tb.setTextSize(11);
            tb.setGravity(Gravity.CENTER);
            tb.setTextColor(k == ti ? Color.WHITE : SUB);
            tb.setBackground(box(k == ti ? ACC : CARD2, k == ti ? ACC : LINE, dp(7)));
            LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(dp(26), dp(26));
            tp.leftMargin = dp(3);
            row.addView(tb, tp);
            final int kk = k;
            tb.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) {
                    snapshot();
                    setType(steps.get(i), kk);
                    sel = i;
                    markDirty();
                    rebuildList();
                    cv.invalidate();
                }
            });
        }

        String[] hints = {"X", "Y", "延迟", "触点"};
        int[] fields = {3, 4, 5, 6};
        LinearLayout fbox = new LinearLayout(this);
        fbox.setOrientation(LinearLayout.HORIZONTAL);
        fbox.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams fbp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        fbp.leftMargin = dp(6);
        row.addView(fbox, fbp);
        for (int k = 0; k < 4; k++) {
            final int f = fields[k];
            final EditText e = new EditText(this);
            e.setInputType(InputType.TYPE_CLASS_NUMBER);
            e.setTextSize(11);
            e.setTextColor(TXT);
            e.setHint(hints[k]);
            e.setHintTextColor(HINT);
            e.setBackground(box(INPUTBG, BORDER2, dp(7)));
            e.setPadding(dp(4), dp(3), dp(4), dp(3));
            e.setSingleLine(true);
            e.setText(String.valueOf(st.length > f ? st[f] : 0));
            LinearLayout.LayoutParams ep = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            ep.leftMargin = dp(3);
            fbox.addView(e, ep);
            e.addTextChangedListener(new TextWatcher() {
                public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
                public void onTextChanged(CharSequence s, int a, int b, int c) { }
                public void afterTextChanged(Editable s) {
                    if (binding) return;
                    int v;
                    try { v = Integer.parseInt(s.toString().trim()); } catch (Exception ex) { return; }
                    if (v < 0) v = 0;
                    // 第 7 位不再限制上限
                    int[] cur2 = steps.get(i);
                    if (cur2[f] == v) return;
                    cur2[f] = v;
                    markDirty();
                    cv.invalidate();
                }
            });
        }

        String[] ops = {"↑", "↓", "⧉", "✕"};
        for (int k = 0; k < 4; k++) {
            TextView ob = new TextView(this);
            ob.setText(ops[k]);
            ob.setTextSize(12);
            ob.setGravity(Gravity.CENTER);
            ob.setTextColor(SUB);
            ob.setBackground(box(CARD2, LINE, dp(7)));
            LinearLayout.LayoutParams op2 = new LinearLayout.LayoutParams(dp(26), dp(26));
            op2.leftMargin = dp(3);
            row.addView(ob, op2);
            final int kk = k;
            ob.setOnClickListener(new View.OnClickListener() {
                public void onClick(View v) { rowOp(i, kk); }
            });
        }
        return row;
    }

    void rowOp(int i, int op) {
        if (i < 0 || i >= steps.size()) return;
        snack();
        if (op == 0) {
            if (i > 0) { Collections.swap(steps, i, i - 1); sel = i - 1; }
        } else if (op == 1) {
            if (i < steps.size() - 1) { Collections.swap(steps, i, i + 1); sel = i + 1; }
        } else if (op == 2) {
            steps.add(i + 1, steps.get(i).clone());
            sel = i + 1;
        } else {
            if (steps.size() <= 1) { toast("至少保留一步"); return; }
            steps.remove(i);
            sel = Math.min(i, steps.size() - 1);
        }
        markDirty();
        rebuildList();
        cv.invalidate();
    }

    void snack() {
        hist.add(dump(steps));
        if (hist.size() > 120) hist.remove(0);
        fut.clear();
    }

    void insertStep() {
        snack();
        int at = sel < 0 ? steps.size() : sel + 1;
        int[] nw;
        if (sel >= 0 && sel < steps.size()) {
            nw = steps.get(sel).clone();
        } else {
            nw = new int[]{0, 1, 0, vw / 2, vh / 2, 4, 0};
        }
        if (nw[5] <= 0) nw[5] = 4;
        steps.add(at, nw);
        sel = at;
        markDirty();
        rebuildList();
        cv.invalidate();
    }

    void undo() {
        if (hist.isEmpty()) return;
        fut.add(dump(steps));
        steps.clear();
        steps.addAll(parse(hist.remove(hist.size() - 1)));
        markDirty();
        rebuildList();
        cv.invalidate();
    }

    void redo() {
        if (fut.isEmpty()) return;
        hist.add(dump(steps));
        steps.clear();
        steps.addAll(parse(fut.remove(fut.size() - 1)));
        markDirty();
        rebuildList();
        cv.invalidate();
    }

    /* ================= 文件操作 ================= */

    void chooseFile() {
        if (names.isEmpty()) { toast("没有找到连招文件"); return; }
        final String[] arr = names.toArray(new String[0]);
        db()
                .setTitle("选择连招文件")
                .setItems(arr, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        if (dirty) {
                            db()
                                    .setMessage("有未保存的修改，确定切换？")
                                    .setPositiveButton("切换", new DialogInterface.OnClickListener() {
                                        public void onClick(DialogInterface dd, int ww) { open(arr[w]); }
                                    })
                                    .setNegativeButton("取消", null).show();
                        } else open(arr[w]);
                    }
                }).show();
    }

    void reload() {
        if (cur == null) return;
        if (dirty) {
            db().setMessage("有未保存的修改，确定重载？")
                    .setPositiveButton("重载", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) { open(cur); }
                    }).setNegativeButton("取消", null).show();
        } else open(cur);
    }

    void doSave() {
        if (cur == null) { toast("没有打开的文件"); return; }
        final String err = validate(steps);
        if (err != null) { toast(err); return; }
        final String content = "json".equals(curFmt) ? dumpJson(steps) : dump(steps);
        final String name = cur;
        new Thread(new Runnable() {
            public void run() {
                String old = readFile(name);
                if (old != null) saveBackup(name, old);
                String meta = statMeta(name);
                final boolean ok = writeFile(name, content, meta);
                final String back = ok ? readFile(name) : null;
                ui.post(new Runnable() {
                    public void run() {
                        if (ok && content.equals(back)) {
                            markClean();
                            toast("已保存 " + steps.size() + " 步（旧内容已备份）");
                        } else {
                            toast("保存失败或校验不一致");
                        }
                    }
                });
            }
        }).start();
    }

    String backupDir() {
        java.io.File d = new java.io.File(getFilesDir(), "backups");
        if (!d.exists()) d.mkdirs();
        return d.getAbsolutePath();
    }

    void saveBackup(String name, String content) {
        try {
            String ts = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
                    .format(new java.util.Date());
            java.io.File f = new java.io.File(backupDir(), name + "." + ts + ".bak");
            java.io.FileOutputStream fo = new java.io.FileOutputStream(f);
            fo.write(content.getBytes("UTF-8"));
            fo.close();
            java.io.File[] all = new java.io.File(backupDir()).listFiles();
            if (all != null && all.length > 40) {
                java.util.Arrays.sort(all, new java.util.Comparator<java.io.File>() {
                    public int compare(java.io.File a, java.io.File b) {
                        return a.getName().compareTo(b.getName());
                    }
                });
                for (int i = 0; i < all.length - 40; i++) all[i].delete();
            }
        } catch (Exception e) { }
    }

    void showBackups() {
        if (cur == null) { toast("没有打开的文件"); return; }
        final java.io.File[] all = new java.io.File(backupDir()).listFiles();
        ArrayList<java.io.File> mine = new ArrayList<java.io.File>();
        if (all != null) for (int i = 0; i < all.length; i++)
            if (all[i].getName().startsWith(cur + ".")) mine.add(all[i]);
        Collections.sort(mine, new java.util.Comparator<java.io.File>() {
            public int compare(java.io.File a, java.io.File b) { return b.getName().compareTo(a.getName()); }
        });
        final String[] items = new String[mine.size() + 3];
        items[0] = "＋ 新建备份（手动存一份）";
        items[1] = "⬇ 导出到手机（/sdcard）";
        items[2] = "⬆ 从手机导入";
        for (int i = 0; i < mine.size(); i++)
            items[i + 3] = mine.get(i).getName().replace(cur + ".", "").replace(".bak", "");
        db().setTitle("备份 / 恢复（共 " + mine.size() + " 份自动备份）")
                .setItems(items, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        if (w == 0) manualBackup();
                        else if (w == 1) exportToSdcard();
                        else if (w == 2) importFromSdcard();
                        else restore(mine.get(w - 3));
                    }
                }).show();
    }

    void manualBackup() {
        final String name = cur;
        new Thread(new Runnable() {
            public void run() {
                String raw = readFile(name);
                if (raw == null) { ui.post(new Runnable(){public void run(){toast("读取失败");}}); return; }
                saveBackup(name, raw);
                ui.post(new Runnable(){public void run(){toast("已新建备份");}});
            }
        }).start();
    }

    void exportToSdcard() {
        final String name = cur;
        new Thread(new Runnable() {
            public void run() {
                String raw = readFile(name);
                if (raw == null) { ui.post(new Runnable(){public void run(){toast("读取失败");}}); return; }
                String ts = new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US)
                        .format(new java.util.Date());
                java.io.File tmp = new java.io.File(getCacheDir(), "exp.dfm");
                try {
                    java.io.FileOutputStream fo = new java.io.FileOutputStream(tmp);
                    fo.write(raw.getBytes("UTF-8"));
                    fo.close();
                } catch (Throwable t) {
                    ui.post(new Runnable(){public void run(){toast("写临时文件失败");}});
                    return;
                }
                final String ext = "json".equals(curFmt) ? ".json" : ".csv";
                final String dst = SDCARD_DIR + "/" + name + "." + ts + ext;
                Res r = exec(NS + "mkdir -p '" + SDCARD_DIR + "' && cp '" + tmp.getAbsolutePath()
                        + "' '" + dst + "'", null);
                final boolean ok = r.code == 0;
                ui.post(new Runnable() {
                    public void run() {
                        toast(ok ? "已导出到手机备份目录" : "导出失败");
                    }
                });
            }
        }).start();
    }

    void importFromSdcard() {
        new Thread(new Runnable() {
            public void run() {
                String out = sh("ls '" + SDCARD_DIR + "' 2>/dev/null", null);
                final ArrayList<String> files = new ArrayList<String>();
                if (out != null) {
                    String[] lines = out.split("\n");
                    for (int i = 0; i < lines.length; i++) {
                        String n = lines[i].trim();
                        if (n.endsWith(".json") || n.endsWith(".csv") || n.endsWith(".dfm")
                                || n.endsWith(".bak") || n.endsWith(".txt")) files.add(n);
                    }
                }
                ui.post(new Runnable() {
                    public void run() {
                        if (files.isEmpty()) { toast("手机备份目录里没有文件"); return; }
                        final String[] arr = files.toArray(new String[0]);
                        db().setTitle("选择要导入的文件")
                                .setItems(arr, new DialogInterface.OnClickListener() {
                                    public void onClick(DialogInterface d, int w) { importOne(arr[w]); }
                                }).show();
                    }
                });
            }
        }).start();
    }

    void importOne(final String fileName) {
        final String name = cur;
        new Thread(new Runnable() {
            public void run() {
                java.io.File tmp = new java.io.File(getCacheDir(), "imp.dfm");
                Res r = exec(NS + "cp '" + SDCARD_DIR + "/" + fileName + "' '" + tmp.getAbsolutePath()
                        + "' && chmod 666 '" + tmp.getAbsolutePath() + "'", null);
                if (r.code != 0) { ui.post(new Runnable(){public void run(){toast("拷贝失败");}}); return; }
                String raw;
                try {
                    java.io.FileInputStream in = new java.io.FileInputStream(tmp);
                    byte[] b = new byte[(int) tmp.length()];
                    in.read(b); in.close();
                    raw = new String(b, "UTF-8");
                } catch (Throwable t) {
                    ui.post(new Runnable(){public void run(){toast("读取失败");}});
                    return;
                }
                final String err = importValidate(raw, name);
                if (err != null) { ui.post(new Runnable(){public void run(){toast(err);}}); return; }
                String old = readFile(name);
                if (old != null) saveBackup(name, old);
                final boolean ok = writeFile(name, raw, statMeta(name));
                ui.post(new Runnable() {
                    public void run() {
                        if (ok) { open(name); toast("已导入并覆盖当前方案"); }
                        else toast("写入失败");
                    }
                });
            }
        }).start();
    }

    static String importValidate(String raw, String name) {
        ArrayList<int[]> st = isJsonName(name) ? parseJson(raw) : parse(raw);
        if (st.isEmpty()) return "文件内容为空或格式不对";
        return validate(st);
    }

    void restore(final java.io.File f) {
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(
                    new java.io.FileInputStream(f), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = r.readLine()) != null) sb.append(line);
            r.close();
            final String content = sb.toString();
            final String name = cur;
            new Thread(new Runnable() {
                public void run() {
                    String meta = statMeta(name);
                    final boolean ok = writeFile(name, content, meta);
                    ui.post(new Runnable() {
                        public void run() {
                            if (ok) { open(name); toast("已恢复备份"); }
                            else toast("恢复失败");
                        }
                    });
                }
            }).start();
        } catch (Exception e) { toast("读取备份失败"); }
    }

    void showRaw() {
        final EditText e = new EditText(this);
        e.setTextSize(11);
        e.setTextColor(TXT);
        e.setBackground(box(INPUTBG, BORDER2, dp(8)));
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        e.setMinLines(10);
        e.setMaxLines(14);
        e.setText(dump(steps));
        db().setTitle("原始文本")
                .setView(e)
                .setPositiveButton("写入", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface d, int w) {
                        ArrayList<int[]> st = parse(e.getText().toString());
                        String err = validate(st);
                        if (err != null) { toast(err); return; }
                        snack();
                        steps.clear();
                        steps.addAll(st);
                        markDirty();
                        rebuildList();
                        cv.invalidate();
                        toast("已载入，点保存写入文件");
                    }
                })
                .setNegativeButton("取消", null).show();
    }

    /* ================= 画布 ================= */

    class CanvasView extends View {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float s = 1f, ox = 0f, oy = 0f;
        int dragIdx = -1;

        CanvasView(Activity a) { super(a); }

        void calc() {
            float w = getWidth(), h = getHeight();
            s = Math.min(w / (float) vw, h / (float) vh);
            ox = (w - vw * s) / 2f;
            oy = (h - vh * s) / 2f;
        }

        protected void onDraw(Canvas c) {
            super.onDraw(c);
            calc();
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1);
            p.setColor(GRID);
            for (int x = 0; x <= vw; x += 100) c.drawLine(ox + x * s, oy, ox + x * s, oy + vh * s, p);
            for (int y = 0; y <= vh; y += 100) c.drawLine(ox, oy + y * s, ox + vw * s, oy + y * s, p);

            if (showLine && steps.size() > 1) {
                p.setColor(0x552F6DF6);
                p.setStrokeWidth(dp(2));
                Path path = new Path();
                for (int i = 0; i < steps.size(); i++) {
                    int[] st = steps.get(i);
                    float px = ox + st[3] * s, py = oy + st[4] * s;
                    if (i == 0) path.moveTo(px, py); else path.lineTo(px, py);
                }
                c.drawPath(path, p);
            }

            p.setStyle(Paint.Style.FILL);
            for (int i = 0; i < steps.size(); i++) {
                int[] st = steps.get(i);
                float px = ox + st[3] * s, py = oy + st[4] * s;
                int ti = typeOf(st);
                int col = ti == 0 ? 0xFF2F6DF6 : (ti == 1 ? 0xFF28A745 : 0xFFE8A33D);
                p.setColor(col);
                c.drawCircle(px, py, dp(i == sel ? 11 : 8), p);
                if (i == sel) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(dp(2));
                    p.setColor(0xFFFFFFFF);
                    c.drawCircle(px, py, dp(11), p);
                    p.setStyle(Paint.Style.FILL);
                }
                if (showNum) {
                    p.setColor(0xFFFFFFFF);
                    p.setTextSize(dp(9));
                    p.setTextAlign(Paint.Align.CENTER);
                    c.drawText(String.valueOf(i + 1), px, py + dp(3), p);
                }
            }

            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1);
            p.setColor(BORDER2);
            c.drawRect(ox, oy, ox + vw * s, oy + vh * s, p);
        }

        public boolean onTouchEvent(MotionEvent e) {
            calc();
            float gx = (e.getX() - ox) / s, gy = (e.getY() - oy) / s;
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                int best = -1;
                float bd = 1e9f;
                for (int i = 0; i < steps.size(); i++) {
                    int[] st = steps.get(i);
                    float dx = (st[3] - gx) * s, dy = (st[4] - gy) * s;
                    float d = (float) Math.hypot(dx, dy);
                    if (d < dp(26) && d < bd) { bd = d; best = i; }
                }
                if (best >= 0) {
                    sel = best;
                    dragIdx = best;
                    snack();
                    rebuildList();
                    invalidate();
                }
            } else if (e.getAction() == MotionEvent.ACTION_MOVE) {
                if (dragIdx >= 0) {
                    int[] st = steps.get(dragIdx);
                    st[3] = Math.max(0, Math.round(gx));
                    st[4] = Math.max(0, Math.round(gy));
                    if (st[3] > vw || st[4] > vh) {
                        vw = Math.max(vw, ((st[3] + 60 + 49) / 50) * 50);
                        vh = Math.max(vh, ((st[4] + 60 + 49) / 50) * 50);
                        ew.setText(String.valueOf(vw));
                        eh.setText(String.valueOf(vh));
                    }
                    markDirty();
                    invalidate();
                }
            } else if (e.getAction() == MotionEvent.ACTION_UP
                    || e.getAction() == MotionEvent.ACTION_CANCEL) {
                if (dragIdx >= 0) {
                    dragIdx = -1;
                    rebuildList();
                }
            }
            return true;
        }
    }
}
