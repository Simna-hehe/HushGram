/*
 * Copyright 2026 HushGram contributors
 * https://github.com/SysAdminDoc/HushGram
 */
package app.hushgram.extension.instagram.misc;

import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.os.Build;

import androidx.annotation.Nullable;

import app.hushgram.extension.instagram.settings.Settings;

/**
 * The lens in the glass tab bar's raised bubble (#289), on Android 13 and newer: the blurred backdrop under
 * the selected tab's bubble drawn a little larger, bending more toward the bubble's rim, as glass would.
 * It is the backdrop the pill already blurs, run through a small shader into a render node of its own, so
 * nothing is read back and no view is touched. Before Android 13 there is no shader to run and the bubble
 * has its rim and gradient alone. A failure turns the lens off for this bar and the bubble carries on.
 *
 * <p>Home's see-through top bar borrows the rim for its bottom edge while the tab bar's bends (#513).
 */
public final class GlassLens {
    /** How much the centre of the bubble magnifies, and how much more its rim bends the backdrop. */
    static final float CENTRE_MAGNIFY = 0.10f;
    static final float RIM_BEND = 0.14f;

    /** How much harder the lens bends under a finger held all the way (#705): its bend times 1 plus this. */
    static final float HOLD_BEND = 1.5f;

    /**
     * The most the lens may pull the backdrop in toward its middle at the rim, centre and rim together, so a
     * strong bend under a finger magnifies without turning the picture inside out.
     */
    static final float MAX_PULL = 0.8f;

    /** How much the lens's middle magnifies at [bend], the slider's scale, times [boost] under a finger. */
    static float centre(float bend, float boost) {
        return Math.min(MAX_PULL, CENTRE_MAGNIFY * bend * boost);
    }

    /** How much more the lens's rim bends at [bend] times [boost], within what {@link #centre} leaves of {@link #MAX_PULL}. */
    static float rimBend(float bend, float boost) {
        return Math.max(0f, Math.min(MAX_PULL - centre(bend, boost), RIM_BEND * bend * boost));
    }

    private static final String SHADER = ""
            + "uniform shader content;\n"
            + "uniform float4 box;\n"
            + "uniform float radius;\n"
            + "uniform float centre;\n"
            + "uniform float rim;\n"
            + "half4 main(float2 p) {\n"
            + "  float2 mid = (box.xy + box.zw) * 0.5;\n"
            + "  float2 hs = (box.zw - box.xy) * 0.5;\n"
            + "  float2 q = abs(p - mid) - (hs - float2(radius));\n"
            + "  float d = length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - radius;\n"
            + "  float inside = clamp(0.5 - d, 0.0, 1.0);\n"
            + "  if (inside <= 0.0) return half4(0.0);\n"
            + "  float depth = clamp(-d / max(1.0, min(hs.x, hs.y)), 0.0, 1.0);\n"
            + "  float bend = (1.0 - depth) * (1.0 - depth);\n"
            + "  float2 source = mid + (p - mid) * (1.0 - centre - rim * bend);\n"
            + "  return content.eval(source) * inside;\n"
            + "}\n";

    /**
     * The liquid pill's rim (#369): within {@link #RIM_BAND} of the edge the backdrop is mirrored across the
     * band's inner line, as {@link #rimSource} works out, so what runs under the edge shows upside down and
     * moves the other way, as it does through the edge of real glass. Inside the band the backdrop is left as is.
     */
    private static final String RIM_SHADER = ""
            + "uniform shader content;\n"
            + "uniform float4 box;\n"
            + "uniform float radius;\n"
            + "uniform float band;\n"
            + "half4 main(float2 p) {\n"
            + "  float2 mid = (box.xy + box.zw) * 0.5;\n"
            + "  float2 hs = (box.zw - box.xy) * 0.5;\n"
            + "  float2 q = abs(p - mid) - (hs - float2(radius));\n"
            + "  float d = length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - radius;\n"
            + "  float inside = clamp(0.5 - d, 0.0, 1.0);\n"
            + "  if (inside <= 0.0) return half4(0.0);\n"
            + "  float2 side = sign(p - mid);\n"
            + "  float2 normal = q.x > 0.0 && q.y > 0.0 ? normalize(q) * side\n"
            + "      : (q.x > q.y ? float2(side.x, 0.0) : float2(0.0, side.y));\n"
            + "  float depth = max(0.0, -d);\n"
            + "  if (depth >= band) return content.eval(p) * inside;\n"
            + "  float2 source = p - normal * (2.0 * (band - depth));\n"
            // The mirror fades in from the band's inner line, so the fold there doesn't draw a second pill's edge.
            + "  float w = smoothstep(0.0, 1.0, 1.0 - depth / band);\n"
            + "  return mix(content.eval(p), content.eval(source), w) * inside;\n"
            + "}\n";

    /**
     * The bevelled rim ({@link Settings#GLASS_TAB_BAR_BEVEL}): within [band] of the edge the backdrop is pulled
     * from further in along the edge's normal (never from past the edge, where there is no backdrop), by a quarter-circle curve that is 0 at the band's inner
     * line and [band] at the edge, so the rim reads as a rounded glass bevel rather than a mirror. The rounded
     * box distance and the circular falloff follow the refraction in Kyant0/backdrop (Apache 2.0), as used by
     * BitChord (GPL-3.0); this is HushGram's own shader.
     */
    private static final String BEVEL_SHADER = ""
            + "uniform shader content;\n"
            + "uniform float4 box;\n"
            + "uniform float radius;\n"
            + "uniform float band;\n"
            + "half4 main(float2 p) {\n"
            + "  float2 mid = (box.xy + box.zw) * 0.5;\n"
            + "  float2 hs = (box.zw - box.xy) * 0.5;\n"
            + "  float2 q = abs(p - mid) - (hs - float2(radius));\n"
            + "  float d = length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - radius;\n"
            + "  float inside = clamp(0.5 - d, 0.0, 1.0);\n"
            + "  if (inside <= 0.0) return half4(0.0);\n"
            + "  float depth = max(0.0, -d);\n"
            + "  if (depth >= band) return content.eval(p) * inside;\n"
            + "  float2 side = sign(p - mid);\n"
            + "  float2 normal = q.x > 0.0 && q.y > 0.0 ? normalize(q) * side\n"
            + "      : (q.x > q.y ? float2(side.x, 0.0) : float2(0.0, side.y));\n"
            + "  float t = 1.0 - depth / band;\n"
            + "  float pull = (1.0 - sqrt(max(0.0, 1.0 - t * t))) * band;\n"
            + "  return content.eval(p - normal * pull) * inside;\n"
            + "}\n";

    /**
     * The bevel's light ({@link Settings#GLASS_TAB_BAR_BEVEL}), as a paint for a thin stroke round the rim: white
     * whose strength is how squarely the edge faces a light from [light], so the top left and bottom right
     * catch it and the other two corners stay dark, as BitChord's glass does.
     */
    private static final String SHINE_SHADER = ""
            + "uniform float4 box;\n"
            + "uniform float radius;\n"
            + "uniform float2 light;\n"
            + "uniform float strength;\n"
            + "half4 main(float2 p) {\n"
            + "  float2 mid = (box.xy + box.zw) * 0.5;\n"
            + "  float2 hs = (box.zw - box.xy) * 0.5;\n"
            + "  float2 q = abs(p - mid) - (hs - float2(radius));\n"
            + "  float2 side = sign(p - mid);\n"
            + "  float2 normal = q.x > 0.0 && q.y > 0.0 ? normalize(q) * side\n"
            + "      : (q.x > q.y ? float2(side.x, 0.0) : float2(0.0, side.y));\n"
            + "  float a = abs(dot(normal, light)) * strength;\n"
            + "  return half4(a, a, a, a);\n"
            + "}\n";

    /**
     * The lifted selection pill's lens ({@link GlassPillMotion}): within [height] of its rim the bar under it (the
     * glass and the tabs) is drawn from further in, by a quarter-circle curve up to [amount] at the edge, so the pill
     * magnifies into its rim as a drop of glass does. Toward its corners the bend splits into a spectrum, red one way
     * and violet the other, strongest on the diagonals. After Kyant0/backdrop's refraction with dispersion (Apache 2.0)
     * as BitChord's lift lens uses it: 12dp deep, 14dp strong.
     */
    static final String PILL_SHADER = ""
            + "uniform shader content;\n"
            + "uniform float4 box;\n"
            + "uniform float radius;\n"
            + "uniform float height;\n"
            + "uniform float amount;\n"
            + "half4 main(float2 p) {\n"
            + "  float2 mid = (box.xy + box.zw) * 0.5;\n"
            + "  float2 hs = (box.zw - box.xy) * 0.5;\n"
            + "  float2 c = p - mid;\n"
            + "  float2 q = abs(c) - (hs - float2(radius));\n"
            + "  float d = length(max(q, float2(0.0))) + min(max(q.x, q.y), 0.0) - radius;\n"
            + "  float inside = clamp(0.5 - d, 0.0, 1.0);\n"
            + "  if (inside <= 0.0) return half4(0.0);\n"
            + "  float depth = max(0.0, -d);\n"
            + "  if (height < 0.5 || depth >= height) return content.eval(p) * inside;\n"
            // The normal off a rounder box than the pill, so it turns smoothly along the straight sides too.
            + "  float soft = min(radius * 1.5, min(hs.x, hs.y));\n"
            + "  float2 k = abs(c) - (hs - float2(soft));\n"
            + "  float2 normal = (k.x >= 0.0 || k.y >= 0.0)\n"
            + "      ? sign(c) * normalize(max(k, float2(0.0001)))\n"
            + "      : sign(c) * (k.x >= k.y ? float2(1.0, 0.0) : float2(0.0, 1.0));\n"
            + "  float t = 1.0 - depth / height;\n"
            + "  float2 bend = -normal * (1.0 - sqrt(max(0.0, 1.0 - t * t))) * amount;\n"
            + "  float2 at = p + bend;\n"
            + "  float2 split = bend * (c.x * c.y) / (hs.x * hs.y);\n"
            // Seven samples across the spectrum, each adding to the channels its colour has.
            + "  half4 o = content.eval(at + split);\n"
            + "  half4 o1 = content.eval(at + split * 0.6667);\n"
            + "  half4 o2 = content.eval(at + split * 0.3333);\n"
            + "  half4 g = content.eval(at);\n"
            + "  half4 o4 = content.eval(at - split * 0.3333);\n"
            + "  half4 o5 = content.eval(at - split * 0.6667);\n"
            + "  half4 o6 = content.eval(at - split);\n"
            + "  half r = (o.r + o1.r + o2.r) / 3.5 + o6.r / 7.0;\n"
            + "  half gr = o1.g / 7.0 + (o2.g + g.g + o4.g) / 3.5;\n"
            + "  half b = (o4.b + o5.b + o6.b) / 3.0;\n"
            + "  half a = (o.a + o1.a + o2.a + g.a + o4.a + o5.a + o6.a) / 7.0;\n"
            + "  return half4(r, gr, b, a) * inside;\n"
            + "}\n";

    /** How bright the bevel's light is at its brightest, BitChord's half-white. */
    static final float SHINE_STRENGTH = 0.5f;
    /** How wide the bevel's light is, in dp. */
    static final float SHINE_WIDTH_DP = 0.75f;
    /** How deep the bevel reaches, as a share of the pill's half height: BitChord's 24dp over its 64dp bar. */
    static final float BEVEL_BAND = 0.75f;

    @Nullable private static RuntimeShader shine;
    @Nullable private static Paint shinePaint;
    private static boolean shineBroken;

    /**
     * Strokes the bevel's light round [box] with [radius] corners into [canvas] at [density], on Android 13 and
     * newer. A failure turns it off for good and the pill carries on without it.
     */
    static void shine(Canvas canvas, RectF box, float radius, float density) {
        shine(canvas, box, radius, density, 1f);
    }

    /** As {@link #shine(Canvas, RectF, float, float)}, at [alpha] of its strength. */
    static void shine(Canvas canvas, RectF box, float radius, float density, float alpha) {
        if (alpha <= 0f) return;
        if (shineBroken || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || !canvas.isHardwareAccelerated()) return;
        try {
            RuntimeShader made = shine;
            Paint paint = shinePaint;
            if (made == null || paint == null) {
                made = new RuntimeShader(SHINE_SHADER);
                paint = new Paint(Paint.ANTI_ALIAS_FLAG);
                paint.setStyle(Paint.Style.STROKE);
                paint.setBlendMode(BlendMode.PLUS);
                paint.setShader(made);
                shine = made;
                shinePaint = paint;
            }
            float width = Math.max(1f, SHINE_WIDTH_DP * density);
            float half = width / 2f;
            made.setFloatUniform("box", box.left, box.top, box.right, box.bottom);
            made.setFloatUniform("radius", Math.max(0f, radius));
            // A light from the top left, at 45 degrees.
            made.setFloatUniform("light", -0.70710677f, -0.70710677f);
            made.setFloatUniform("strength", SHINE_STRENGTH * Math.min(1f, alpha));
            paint.setStrokeWidth(width);
            float r = Math.max(0f, radius - half);
            canvas.drawRoundRect(box.left + half, box.top + half, box.right - half, box.bottom - half, r, r, paint);
        } catch (Throwable failure) {
            shineBroken = true;
            GlassTabBar.diagnose("bevel light failed", failure);
        }
    }

    /** How deep the rim's mirrored band reaches into the pill, as a share of the pill's half height. */
    static final float RIM_BAND = 0.42f;

    /**
     * How far in from the edge the rim samples the backdrop for a point [depth] in from it, in a band [band]
     * deep: past the band, the point itself, and within it, the mirror image across the band's inner line, so
     * the edge shows what's 2 x [band] in and the order runs backwards. The same sum as {@link #RIM_SHADER}.
     */
    static float rimSource(float depth, float band) {
        return depth < band ? 2f * band - depth : depth;
    }

    /** The deepest the rim's band may reach, as a share of the pill's half height, whatever the strength. */
    static final float MAX_RIM_BAND = 0.95f;

    /** [percent] as the multiplier the bend is scaled by, kept inside the slider's range. */
    static float scale(int percent) {
        return Math.max(0, Math.min(200, percent)) / 100f;
    }

    /** The rim's band at [percent] of its standard depth, as a share of the pill's half height. */
    static float bandShare(int percent) {
        return Math.min(MAX_RIM_BAND, RIM_BAND * scale(percent));
    }

    /** Whether this Android can run the lens at all. */
    static boolean supported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU;
    }

    /** Whether this is the pill's rim (#369) rather than the bubble's lens (#289). */
    private final boolean rim;
    /** A strength to draw at instead of the saved one, in percent, while a slider is being dragged. -1 for none. */
    int strengthNow = -1;
    /** What the bubble's bend is multiplied by under a held finger (#705): 1 with none. The rim ignores it. */
    float boost = 1f;
    @Nullable private RenderNode node;
    @Nullable private RuntimeShader shader;
    private boolean broken;

    /** The bubble's lens. */
    GlassLens() {
        this(false);
    }

    /** The bubble's lens, or with [rim] the pill's rim. */
    public GlassLens(boolean rim) {
        this.rim = rim;
        this.bevel = rim && Settings.GLASS_TAB_BAR_BEVEL.get();
    }

    /** Whether this rim is the bevelled one ({@link Settings#GLASS_TAB_BAR_BEVEL}) rather than the mirror. */
    private final boolean bevel;

    /** The bend's strength in percent: the one being dragged, else the slider's, else the standard for a bar with no bend switch on. */
    int percent() {
        if (strengthNow >= 0) return strengthNow;
        return Settings.GLASS_TAB_BAR_REFRACT.get() ? Settings.GLASS_TAB_BAR_REFRACT_STRENGTH.get() : 100;
    }

    /** How many times the lens was asked to paint, and how many it painted. Read by tests. */
    int asked;
    int painted;

    /**
     * Draws the lens over [box] ([radius] corners), in the bar's coordinates, into [canvas]. [backdrop] is
     * the pill's blurred backdrop node, which the pill draws at [nodeLeft], [nodeTop] and [downsample] times
     * its size. [width] and [height] are the bar's. Says whether the lens drew.
     */
    boolean paint(Canvas canvas, @Nullable RenderNode backdrop, float nodeLeft, float nodeTop, float downsample,
            int width, int height, RectF box, float radius) {
        return paint(canvas, backdrop, nodeLeft, nodeTop, downsample, width, height, box, radius,
                Math.min(box.width(), box.height()));
    }

    /**
     * {@link #paint(Canvas, RenderNode, float, float, float, int, int, RectF, float)} with the rim's band a share
     * of half of [across] rather than of the box's shorter side, for a box that runs on past the glass.
     */
    public boolean paint(Canvas canvas, @Nullable RenderNode backdrop, float nodeLeft, float nodeTop, float downsample,
            int width, int height, RectF box, float radius, float across) {
        asked++;
        if (broken || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || backdrop == null || width <= 0 || height <= 0 || !canvas.isHardwareAccelerated()) {
            return false;
        }
        try {
            RuntimeShader lens = shader;
            if (lens == null) {
                lens = new RuntimeShader(rim ? (bevel ? BEVEL_SHADER : RIM_SHADER) : SHADER);
                shader = lens;
            }
            RenderNode layer = node;
            if (layer == null) {
                layer = new RenderNode(rim ? "hushgram-glass-rim" : "hushgram-glass-lens");
                node = layer;
            }
            lens.setFloatUniform("box", box.left, box.top, box.right, box.bottom);
            lens.setFloatUniform("radius", Math.max(0f, radius));
            if (rim) {
                float share = bevel ? Math.min(MAX_RIM_BAND, BEVEL_BAND * scale(percent())) : bandShare(percent());
                lens.setFloatUniform("band", share * across / 2f);
            } else {
                float bend = scale(percent());
                lens.setFloatUniform("centre", centre(bend, boost));
                lens.setFloatUniform("rim", rimBend(bend, boost));
            }
            layer.setPosition(0, 0, width, height);
            layer.setRenderEffect(RenderEffect.createRuntimeShaderEffect(lens, "content"));
            Canvas recording = layer.beginRecording(width, height);
            try {
                recording.translate(nodeLeft, nodeTop);
                recording.scale(downsample, downsample);
                recording.drawRenderNode(backdrop);
            } finally {
                layer.endRecording();
            }
            canvas.drawRenderNode(layer);
            painted++;
            return true;
        } catch (Throwable failure) {
            broken = true;
            GlassTabBar.diagnose("lens failed", failure);
            return false;
        }
    }

    /** Lets go of the lens's render node. */
    public void discard() {
        RenderNode layer = node;
        node = null;
        shader = null;
        if (layer != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) layer.discardDisplayList();
    }
}
