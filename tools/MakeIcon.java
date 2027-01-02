// Builds the launcher icon (Empire Points medal) for both apps.
// Run with JDK 11+:  java tools/MakeIcon.java <EmpirePoints_90.png> <app/src/main/res> [<more res dirs>...]
// The medal is the game's own EmpirePoints_90.png from assets/game/GeneralAssetGroup_UI.swf
// (the largest size the game ships; there is no vector version). Writes, per density:
//   mipmap-<d>/ic_launcher.png              legacy square icon
//   mipmap-<d>/ic_launcher_foreground.png   adaptive foreground (108dp, medal inside the 66dp safe zone)
//   mipmap-<d>/ic_launcher_background.png   adaptive background (navy with a soft gold glow)
// plus mipmap-anydpi-v26/ic_launcher.xml and ic_launcher_round.xml.
import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.nio.file.*;

public class MakeIcon {
    static final String[] DENSITY = {"mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"};
    static final double[] SCALE = {1, 1.5, 2, 3, 4};

    public static void main(String[] a) throws Exception {
        BufferedImage medal = smoothUp(ImageIO.read(new File(a[0])), 720);
        for (int r = 1; r < a.length; r++) {
            Path res = Paths.get(a[r]);
            for (int i = 0; i < DENSITY.length; i++) {
                Path dir = res.resolve("mipmap-" + DENSITY[i]);
                Files.createDirectories(dir);
                int adaptive = (int) Math.round(108 * SCALE[i]);
                ImageIO.write(foreground(medal, adaptive), "png", dir.resolve("ic_launcher_foreground.png").toFile());
                ImageIO.write(background(adaptive), "png", dir.resolve("ic_launcher_background.png").toFile());
                ImageIO.write(legacy(medal, (int) Math.round(48 * SCALE[i])), "png", dir.resolve("ic_launcher.png").toFile());
            }
            Path any = res.resolve("mipmap-anydpi-v26");
            Files.createDirectories(any);
            String xml = "<?xml version=\"1.0\" encoding=\"utf-8\"?>\r\n"
                    + "<adaptive-icon xmlns:android=\"http://schemas.android.com/apk/res/android\">\r\n"
                    + "    <background android:drawable=\"@mipmap/ic_launcher_background\" />\r\n"
                    + "    <foreground android:drawable=\"@mipmap/ic_launcher_foreground\" />\r\n"
                    + "</adaptive-icon>\r\n";
            Files.writeString(any.resolve("ic_launcher.xml"), xml);
            Files.writeString(any.resolve("ic_launcher_round.xml"), xml);
        }
    }

    /** Upscales in 2x bicubic steps (much smoother than one big jump), then down to the exact size. */
    static BufferedImage smoothUp(BufferedImage src, int size) {
        BufferedImage cur = argb(src);
        while (cur.getWidth() * 2 <= size * 2 && cur.getWidth() < size) cur = resize(cur, cur.getWidth() * 2);
        return resize(cur, size);
    }

    static BufferedImage resize(BufferedImage src, int size) {
        BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = hq(out);
        g.drawImage(src, 0, 0, size, size, null);
        g.dispose();
        return out;
    }

    static BufferedImage argb(BufferedImage src) {
        BufferedImage out = new BufferedImage(src.getWidth(), src.getHeight(), BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        g.drawImage(src, 0, 0, null);
        g.dispose();
        return out;
    }

    static Graphics2D hq(BufferedImage img) {
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_ALPHA_INTERPOLATION, RenderingHints.VALUE_ALPHA_INTERPOLATION_QUALITY);
        return g;
    }

    /** Medal with a soft drop shadow, centred in a square of the given size. */
    static void drawMedal(Graphics2D g, BufferedImage medal, double cx, double cy, double size) {
        int s = (int) Math.round(size);
        BufferedImage m = resize(medal, s);
        BufferedImage shadow = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < s; y++)
            for (int x = 0; x < s; x++) {
                int alpha = (m.getRGB(x, y) >>> 24) * 110 / 255;
                shadow.setRGB(x, y, alpha << 24);
            }
        shadow = blur(shadow, Math.max(1, s / 40));
        int x = (int) Math.round(cx - size / 2), y = (int) Math.round(cy - size / 2);
        g.drawImage(shadow, x, y + Math.max(1, s / 36), null);
        g.drawImage(m, x, y, null);
    }

    static BufferedImage blur(BufferedImage src, int r) {
        int w = src.getWidth(), h = src.getHeight();
        BufferedImage tmp = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int sum = 0, n = 0;
                for (int k = -r; k <= r; k++) { int xx = x + k; if (xx >= 0 && xx < w) { sum += src.getRGB(xx, y) >>> 24; n++; } }
                tmp.setRGB(x, y, (sum / n) << 24);
            }
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int sum = 0, n = 0;
                for (int k = -r; k <= r; k++) { int yy = y + k; if (yy >= 0 && yy < h) { sum += tmp.getRGB(x, yy) >>> 24; n++; } }
                out.setRGB(x, y, (sum / n) << 24);
            }
        return out;
    }

    static void paintBackground(Graphics2D g, double x, double y, double w, double h) {
        // navy like the shell's panels (GameUi NAVY_TOP / NAVY_BOTTOM / NAVY_DEEP)
        g.setPaint(new GradientPaint((float) x, (float) y, new Color(0x2C4F80), (float) x, (float) (y + h), new Color(0x0C1A30)));
        g.fill(new Rectangle2D.Double(x, y, w, h));
        // soft gold glow behind the medal
        float cx = (float) (x + w / 2), cy = (float) (y + h * 0.48);
        g.setPaint(new RadialGradientPaint(cx, cy, (float) (w * 0.42), new float[]{0f, 0.55f, 1f},
                new Color[]{new Color(246, 215, 122, 120), new Color(217, 169, 62, 45), new Color(217, 169, 62, 0)}));
        g.fill(new Rectangle2D.Double(x, y, w, h));
    }

    static BufferedImage background(int size) {
        BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = hq(out);
        paintBackground(g, 0, 0, size, size);
        g.dispose();
        return out;
    }

    static BufferedImage foreground(BufferedImage medal, int size) {
        BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = hq(out);
        // safe zone is a 66dp circle in the 108dp square; the medal art reaches its corners, so 52dp keeps it inside
        drawMedal(g, medal, size / 2.0, size / 2.0, size * 52 / 108.0);
        g.dispose();
        return out;
    }

    static BufferedImage legacy(BufferedImage medal, int size) {
        BufferedImage out = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = hq(out);
        double pad = size * 0.04, r = size * 0.22, edge = Math.max(1, size * 0.035);
        RoundRectangle2D outer = new RoundRectangle2D.Double(pad, pad, size - 2 * pad, size - 2 * pad, r, r);
        g.setPaint(new GradientPaint(0, 0, new Color(0xF6D77A), 0, size, new Color(0x7A5414)));
        g.fill(outer);
        RoundRectangle2D inner = new RoundRectangle2D.Double(pad + edge, pad + edge, size - 2 * (pad + edge), size - 2 * (pad + edge), r - edge, r - edge);
        Shape clip = g.getClip();
        g.clip(inner);
        paintBackground(g, inner.getX(), inner.getY(), inner.getWidth(), inner.getHeight());
        g.setClip(clip);
        drawMedal(g, medal, size / 2.0, size / 2.0, size * 0.80);
        g.dispose();
        return out;
    }
}
