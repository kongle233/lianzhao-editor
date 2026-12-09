package com.zafiro.lianzhao;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.View;
import android.view.WindowManager;

import de.robv.android.xposed.IXposedHookLoadPackage;
import de.robv.android.xposed.XC_MethodHook;
import de.robv.android.xposed.XposedBridge;
import de.robv.android.xposed.callbacks.XC_LoadPackage;

/**
 * 内置于连招编辑器的 Xposed 模块：
 * 1) 去掉"再按一次取消"，播放中点击直接忽略；
 * 2) 按每条指令各自的倍数放大按钮（视觉 + 点击区域）；
 * 3) 播放期间把按钮窗口设为不可触摸，让注入的触摸穿透到游戏，
 *    避免连招落点被按钮自己拦截；播放结束后恢复。
 */
public class Hook implements IXposedHookLoadPackage {

    static final String PKG = "com.oplus.games";
    static final String TAG = "[LZ] ";
    static final String TRIGGER =
            "com.oplus.games.feature.gameautomation.combo.play.GameComboTriggerKeyView";
    static final String VIEWMODEL =
            "com.oplus.games.feature.gameautomation.combo.play.GameComboPlayViewModel";
    static final String SCALE_FILE = "/data/data/com.oplus.games/files/lz_button_scale.txt";

    private static final HashMap<String, Float> sScales = new HashMap<String, Float>();
    private static float sDefault = 1.0f;

    private static DisplayMetrics sDm = null;
    private static float sDensity = 0f, sScaled = 0f;
    private static int sDpi = 0;
    private static volatile float sCurrent = 1.0f;

    /** 播放时延迟启动，等窗口属性生效（毫秒） */
    static final long START_DELAY_MS = 100L;
    private static volatile boolean sBypass = false;
    private static Method sOnClick = null;

    /** 所有已创建的连招按钮 */
    private static final ArrayList<Object> sViews = new ArrayList<Object>();

    public void handleLoadPackage(XC_LoadPackage.LoadPackageParam lp) throws Throwable {
        if (!PKG.equals(lp.packageName)) return;
        readScaleConfig();
        XposedBridge.log(TAG + "loaded " + lp.processName + ", default=" + sDefault + ", map=" + sScales);

        hookNoCancel(lp);
        hookButtonScale(lp);
        hookPlayState(lp);
    }

    /* ---------------- 配置 ---------------- */

    private static void readScaleConfig() {
        try {
            File f = new File(SCALE_FILE);
            if (!f.exists()) return;
            BufferedReader r = new BufferedReader(new FileReader(f));
            String line;
            while ((line = r.readLine()) != null) {
                line = line.trim();
                if (line.length() == 0) continue;
                int eq = line.indexOf('=');
                try {
                    if (eq < 0) {
                        sDefault = Float.parseFloat(line);
                    } else {
                        String k = line.substring(0, eq).trim();
                        float v = Float.parseFloat(line.substring(eq + 1).trim());
                        if ("default".equals(k)) sDefault = v;
                        else sScales.put(k, Float.valueOf(v));
                    }
                } catch (Throwable ignored) { }
            }
            r.close();
        } catch (Throwable t) {
            XposedBridge.log(TAG + "read scale fail " + t);
        }
    }

    private static float pickScale(Object[] args) {
        try {
            if (args != null) {
                for (int i = 0; i < args.length; i++) {
                    Object a = args[i];
                    if (a == null) continue;
                    if (!a.getClass().getName().endsWith("ComboKeyEntity")) continue;
                    Method getId = a.getClass().getMethod("getId", new Class[0]);
                    Object id = getId.invoke(a, new Object[0]);
                    if (id instanceof String) {
                        Float v = sScales.get((String) id);
                        if (v != null) return v.floatValue();
                    }
                }
            }
        } catch (Throwable t) {
            XposedBridge.log(TAG + "pickScale fail " + t);
        }
        return sDefault;
    }

    /* ---------------- 点击守卫 ---------------- */

    private void hookNoCancel(XC_LoadPackage.LoadPackageParam lp) {
        try {
            Class<?> cls = Class.forName(TRIGGER, false, lp.classLoader);
            final Method onClick = cls.getDeclaredMethod("onClick", View.class);
            sOnClick = onClick;
            XposedBridge.hookMethod(onClick, new XC_MethodHook() {
                protected void beforeHookedMethod(MethodHookParam p) {
                    if (sBypass) return;
                    try {
                        Field f = p.thisObject.getClass().getDeclaredField("t");
                        f.setAccessible(true);
                        if (f.getBoolean(p.thisObject)) {
                            // 正在播放：忽略本次点击
                            p.setResult(null);
                            return;
                        }
                        // 先把按钮设为不可触摸，等 WindowManager 生效后再启动播放，
                        // 否则注入的触摸会落在按钮上而不是游戏里
                        setAllTouchable(false);
                        p.setResult(null);

                        final Object self = p.thisObject;
                        final Object[] args = p.args;
                        Looper main = Looper.getMainLooper();
                        if (main == null) return;
                        new Handler(main).postDelayed(new Runnable() {
                            public void run() {
                                sBypass = true;
                                try {
                                    sOnClick.invoke(self, args);
                                } catch (Throwable t) {
                                    XposedBridge.log(TAG + "replay fail " + t);
                                } finally {
                                    sBypass = false;
                                }
                            }
                        }, START_DELAY_MS);

                        // 兜底：万一收不到结束回调，5 秒后恢复可点击
                        new Handler(main).postDelayed(new Runnable() {
                            public void run() { applyTouchable(true); }
                        }, 5000);
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "guard fail " + t);
                    }
                }
            });
            XposedBridge.log(TAG + "hooked onClick");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "trigger miss " + t);
        }
    }

    /* ---------------- 尺寸 ---------------- */

    private void hookButtonScale(XC_LoadPackage.LoadPackageParam lp) {
        try {
            Class<?> cls = Class.forName(TRIGGER, false, lp.classLoader);
            for (Constructor<?> ctor : cls.getDeclaredConstructors()) {
                XposedBridge.hookMethod(ctor, new XC_MethodHook() {
                    protected void beforeHookedMethod(MethodHookParam p) {
                        sCurrent = pickScale(p.args);
                        if (sCurrent == 1.0f) return;
                        try {
                            Context ctx = null;
                            for (int i = 0; i < p.args.length; i++) {
                                if (p.args[i] instanceof Context) { ctx = (Context) p.args[i]; break; }
                            }
                            if (ctx == null) return;
                            sDm = ctx.getResources().getDisplayMetrics();
                            sDensity = sDm.density;
                            sScaled = sDm.scaledDensity;
                            sDpi = sDm.densityDpi;
                            sDm.density = sDensity * sCurrent;
                            sDm.scaledDensity = sScaled * sCurrent;
                            sDm.densityDpi = Math.round(sDpi * sCurrent);
                        } catch (Throwable t) {
                            sDm = null;
                            XposedBridge.log(TAG + "density boost fail " + t);
                        }
                    }
                    protected void afterHookedMethod(MethodHookParam p) {
                        if (sDm != null) {
                            try {
                                sDm.density = sDensity;
                                sDm.scaledDensity = sScaled;
                                sDm.densityDpi = sDpi;
                            } catch (Throwable ignored) { }
                            sDm = null;
                        }
                        sCurrent = 1.0f;
                        if (p.thisObject != null) sViews.add(p.thisObject);
                    }
                });
            }
            XposedBridge.log(TAG + "button scale hooked");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "scale hook miss " + t);
        }
    }

    /* ---------------- 播放期间让按钮不接收触摸 ---------------- */

    private void hookPlayState(XC_LoadPackage.LoadPackageParam lp) {
        try {
            final Class<?> cls = Class.forName(VIEWMODEL, false, lp.classLoader);
            Method k = null;
            Method[] ms = cls.getDeclaredMethods();
            for (int i = 0; i < ms.length; i++) {
                if ("k".equals(ms[i].getName())
                        && ms[i].getParameterTypes().length == 1
                        && ms[i].getParameterTypes()[0] == String.class) {
                    k = ms[i];
                    break;
                }
            }
            if (k == null) {
                XposedBridge.log(TAG + "viewmodel.k not found");
                return;
            }
            XposedBridge.hookMethod(k, new XC_MethodHook() {
                protected void afterHookedMethod(MethodHookParam p) {
                    try {
                        Object a = (p.args != null && p.args.length > 0) ? p.args[0] : null;
                        if (!(a instanceof String)) return;
                        String s = (String) a;
                        if ("START".equals(s)) {
                            setAllTouchable(false);
                        } else if ("FINISH".equals(s) || "CANCEL".equals(s)) {
                            setAllTouchable(true);
                        }
                    } catch (Throwable t) {
                        XposedBridge.log(TAG + "playstate fail " + t);
                    }
                }
            });
            XposedBridge.log(TAG + "hooked play state");
        } catch (Throwable t) {
            XposedBridge.log(TAG + "playstate hook miss " + t);
        }
    }

    /** 切到主线程执行，避免 ViewRootImpl 的线程检查 */
    private static void setAllTouchable(final boolean touchable) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            applyTouchable(touchable);
        } else {
            Looper main = Looper.getMainLooper();
            if (main == null) return;
            new Handler(main).post(new Runnable() {
                public void run() { applyTouchable(touchable); }
            });
        }
    }

    /** 播放期间按钮窗口设 FLAG_NOT_TOUCHABLE，让触摸穿透给游戏 */
    private static void applyTouchable(boolean touchable) {
        Object[] arr = sViews.toArray();
        int changed = 0;
        for (int i = 0; i < arr.length; i++) {
            try {
                View v = (View) arr[i];
                Method getM = v.getClass().getDeclaredMethod("getMParams", new Class[0]);
                getM.setAccessible(true);
                WindowManager.LayoutParams lp =
                        (WindowManager.LayoutParams) getM.invoke(v, new Object[0]);
                int flag = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
                int flags = touchable ? (lp.flags & ~flag) : (lp.flags | flag);
                if (flags == lp.flags) continue;
                lp.flags = flags;
                WindowManager wm = (WindowManager) v.getContext().getSystemService(Context.WINDOW_SERVICE);
                if (wm != null) wm.updateViewLayout(v, lp);
                changed++;
            } catch (Throwable t) {
                XposedBridge.log(TAG + "touchable fail " + t);
            }
        }
        if (changed > 0) {
            XposedBridge.log(TAG + "touchable=" + touchable + " on " + changed + " views");
        }
    }
}
