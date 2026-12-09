package ru.denis.dock;

import android.content.Context;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.DisplayMetrics;

/** Sharp icons: app icons at the highest density the app ships, system icons drawn in code. */
final class IconFactory {
    static final int S = 288; // render size in pixels

    private IconFactory() {
    }

    /** The app's icon at its highest available density; adaptive icons are rendered full-bleed. */
    static Drawable appIcon(Context c, ResolveInfo ri) {
        PackageManager pm = c.getPackageManager();
        Drawable d = null;
        try {
            Resources r = pm.getResourcesForApplication(ri.activityInfo.applicationInfo);
            int id = ri.activityInfo.getIconResource();
            if (id != 0) d = r.getDrawableForDensity(id, DisplayMetrics.DENSITY_XXXHIGH, null);
        } catch (Exception ignored) {
        }
        if (d == null) {
            try {
                d = ri.loadIcon(pm);
            } catch (Exception e) {
                return null;
            }
        }
        Bitmap b = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        if (d instanceof AdaptiveIconDrawable) {
            AdaptiveIconDrawable a = (AdaptiveIconDrawable) d;
            int o = S / 4;
            Drawable bg = a.getBackground(), fg = a.getForeground();
            if (bg != null) {
                bg.setBounds(-o, -o, S + o, S + o);
                bg.draw(cv);
            }
            if (fg != null) {
                fg.setBounds(-o, -o, S + o, S + o);
                fg.draw(cv);
            }
        } else {
            d.setBounds(0, 0, S, S);
            d.setFilterBitmap(true);
            d.draw(cv);
        }
        return new BitmapDrawable(c.getResources(), b);
    }

    private static Bitmap base(int top, int bottom) {
        Bitmap b = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new LinearGradient(0, 0, S * 0.3f, S, top, bottom, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, S, S, p);
        // soft top highlight, like macOS Big Sur icons
        Paint h = new Paint(Paint.ANTI_ALIAS_FLAG);
        h.setShader(new LinearGradient(0, 0, 0, S * 0.55f, 0x33FFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, S, S * 0.55f, h);
        return b;
    }

    /** Live wallpapers: a framed landscape with a sun, on a violet-to-pink gradient. */
    static Drawable wallpapers(Context ctx) {
        Bitmap b = base(0xFF8E5CF7, 0xFFE9488E);
        Canvas c = new Canvas(b);
        Paint w = new Paint(Paint.ANTI_ALIAS_FLAG);
        w.setColor(0xFFFFFFFF);
        w.setStyle(Paint.Style.STROKE);
        w.setStrokeWidth(S * 0.045f);
        RectF frame = new RectF(S * 0.2f, S * 0.26f, S * 0.8f, S * 0.74f);
        c.drawRoundRect(frame, S * 0.06f, S * 0.06f, w);
        Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
        f.setColor(0xFFFFFFFF);
        c.save();
        c.clipRect(frame);
        Path m = new Path();
        m.moveTo(S * 0.2f, S * 0.74f);
        m.lineTo(S * 0.38f, S * 0.5f);
        m.lineTo(S * 0.5f, S * 0.62f);
        m.lineTo(S * 0.6f, S * 0.52f);
        m.lineTo(S * 0.8f, S * 0.74f);
        m.close();
        c.drawPath(m, f);
        c.restore();
        c.drawCircle(S * 0.64f, S * 0.38f, S * 0.05f, f);
        // play badge
        Paint pb = new Paint(Paint.ANTI_ALIAS_FLAG);
        pb.setColor(0xFFFFFFFF);
        c.drawCircle(S * 0.76f, S * 0.74f, S * 0.12f, pb);
        Paint tri = new Paint(Paint.ANTI_ALIAS_FLAG);
        tri.setColor(0xFFC04BB8);
        Path t = new Path();
        t.moveTo(S * 0.73f, S * 0.68f);
        t.lineTo(S * 0.73f, S * 0.80f);
        t.lineTo(S * 0.83f, S * 0.74f);
        t.close();
        c.drawPath(t, tri);
        return new BitmapDrawable(ctx.getResources(), b);
    }

    /** All apps: a 3x3 grid of coloured tiles, Launchpad style. */
    static Drawable allApps(Context ctx) {
        Bitmap b = base(0xFF4A4A55, 0xFF1D1D24);
        Canvas c = new Canvas(b);
        int[] colors = {0xFFFF5F57, 0xFFFFBD2E, 0xFF28C840, 0xFF0A84FF, 0xFFBF5AF2, 0xFFFF9F0A,
                0xFF64D2FF, 0xFFFF375F, 0xFF30D158};
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        float cell = S * 0.16f, gap = S * 0.05f;
        float start = (S - (cell * 3 + gap * 2)) / 2f;
        for (int i = 0; i < 9; i++) {
            float x = start + (i % 3) * (cell + gap), y = start + (i / 3) * (cell + gap);
            p.setColor(colors[i]);
            c.drawRoundRect(new RectF(x, y, x + cell, y + cell), cell * 0.3f, cell * 0.3f, p);
        }
        return new BitmapDrawable(ctx.getResources(), b);
    }

    /** Settings: a machined gear on brushed grey. */
    static Drawable settings(Context ctx) {
        Bitmap b = base(0xFFC9CCD3, 0xFF7E828C);
        Canvas c = new Canvas(b);
        float cx = S / 2f, cy = S / 2f;
        Paint g = new Paint(Paint.ANTI_ALIAS_FLAG);
        g.setShader(new LinearGradient(0, S * 0.2f, 0, S * 0.8f, 0xFF5A5E66, 0xFF2E3137, Shader.TileMode.CLAMP));
        int teeth = 10;
        float rOut = S * 0.36f, rIn = S * 0.29f;
        Path gear = new Path();
        for (int i = 0; i < teeth * 2; i++) {
            double a0 = Math.PI * 2 * i / (teeth * 2);
            double a1 = Math.PI * 2 * (i + 1) / (teeth * 2);
            float r = (i % 2 == 0) ? rOut : rIn;
            float x0 = cx + (float) Math.cos(a0 + 0.04) * r, y0 = cy + (float) Math.sin(a0 + 0.04) * r;
            float x1 = cx + (float) Math.cos(a1 - 0.04) * r, y1 = cy + (float) Math.sin(a1 - 0.04) * r;
            if (i == 0) gear.moveTo(x0, y0);
            else gear.lineTo(x0, y0);
            gear.lineTo(x1, y1);
        }
        gear.close();
        c.drawPath(gear, g);
        Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        ring.setColor(0xFFB8BCC4);
        c.drawCircle(cx, cy, S * 0.17f, ring);
        Paint hub = new Paint(Paint.ANTI_ALIAS_FLAG);
        hub.setShader(new LinearGradient(0, cy - S * 0.1f, 0, cy + S * 0.1f, 0xFF6C7078, 0xFF3A3D44, Shader.TileMode.CLAMP));
        c.drawCircle(cx, cy, S * 0.1f, hub);
        return new BitmapDrawable(ctx.getResources(), b);
    }

    /** Night mode: a crescent moon and stars on a deep navy sky. */
    static Drawable night(Context ctx) {
        Bitmap b = base(0xFF1B2A55, 0xFF05070F);
        Canvas c = new Canvas(b);
        Path moon = new Path();
        moon.addCircle(S * 0.47f, S * 0.5f, S * 0.24f, Path.Direction.CW);
        Path cut = new Path();
        cut.addCircle(S * 0.58f, S * 0.42f, S * 0.21f, Path.Direction.CW);
        moon.op(cut, Path.Op.DIFFERENCE);
        Paint m = new Paint(Paint.ANTI_ALIAS_FLAG);
        m.setShader(new LinearGradient(0, S * 0.26f, 0, S * 0.74f, 0xFFFFF4C9, 0xFFF2C94C, Shader.TileMode.CLAMP));
        c.drawPath(moon, m);
        Paint st = new Paint(Paint.ANTI_ALIAS_FLAG);
        st.setColor(0xFFFFFFFF);
        c.drawCircle(S * 0.72f, S * 0.28f, S * 0.022f, st);
        c.drawCircle(S * 0.8f, S * 0.5f, S * 0.014f, st);
        c.drawCircle(S * 0.66f, S * 0.68f, S * 0.017f, st);
        c.drawCircle(S * 0.28f, S * 0.24f, S * 0.012f, st);
        return new BitmapDrawable(ctx.getResources(), b);
    }
}
