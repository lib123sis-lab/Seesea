// SPDX-License-Identifier: LGPL-2.1-or-later
package org.fcitx.fcitx5.android.data.theme;

/** Center the subject of an asset without extending its edges past the viewport. */
public final class GalleryCrop {
    public final float scale, left, top;

    private GalleryCrop(int sw, int sh, int width, int height, float x, float y) {
        this(sw, sh, width, height, x, y, 1f);
    }

    private GalleryCrop(int sw, int sh, int width, int height, float x, float y, float zoom) {
        scale = Math.max((float) width / sw, (float) height / sh) * zoom;
        left = offset(sw * scale, width, x);
        top = offset(sh * scale, height, y);
    }

    private static float offset(float image, int viewport, float focus) {
        return Math.min(0f, Math.max(viewport - image, viewport * .5f - focus * image));
    }

    // Preserve the usual focal point unless a short deck would push most of
    // the river below the bottom edge. Keep at least a third of the view for water.
    private static GalleryCrop river(int sw, int sh, int width, int height,
                                     float x, float y, float zoom, float waterline) {
        float visible = height / (sh * Math.max((float) width / sw, (float) height / sh) * zoom);
        return new GalleryCrop(sw, sh, width, height, x, Math.max(y, waterline - visible / 6f), zoom);
    }

    public static GalleryCrop forPhoto(String name, int sw, int sh, int width, int height) {
        if (sw <= 0 || sh <= 0 || width <= 0 || height <= 0) return null;
        // Keep the horizon and visible water in frame for short or landscape keyboards.
        switch (name) {
            case "Everest": return new GalleryCrop(sw, sh, width, height, .38f, .24f);
            case "Qiantang": return new GalleryCrop(sw, sh, width, height, .58f, .45f);
            // Anqing: the sun is at .41, and its reflection begins at .63.
            case "Putuo": return river(sw, sh, width, height, .50f, .49f, 1f, .63f);
            case "Sanxia": return river(sw, sh, width, height, .50f, .50f, 1f, .54f);
            case "Guilin": return new GalleryCrop(sw, sh, width, height, .70f, .60f);
            case "Erhai": return new GalleryCrop(sw, sh, width, height, .58f, .53f);
            case "Hangzhou": return new GalleryCrop(sw, sh, width, height, .46f, .58f);
            case "Seine": return new GalleryCrop(sw, sh, width, height, .45f, .79f);
            case "Thames": return new GalleryCrop(sw, sh, width, height, .50f, .80f);
            case "Hutiaoxia": return river(sw, sh, width, height, .69f, .72f, 1.24f, .82f);
            case "Jinhua": return new GalleryCrop(sw, sh, width, height, .50f, .64f);
            case "Haizi": return new GalleryCrop(sw, sh, width, height, .50f, .43f);
            case "Hesse": return new GalleryCrop(sw, sh, width, height, .68f, .44f);
            case "Paris": return new GalleryCrop(sw, sh, width, height, .45f, .65f);
            default: return new GalleryCrop(sw, sh, width, height, .5f, .5f);
        }
    }
}
