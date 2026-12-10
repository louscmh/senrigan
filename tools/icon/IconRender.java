// Renders the Senrigan app icon's raster parts from design/icon.md (Lantern palette):
//   app/src/main/res/drawable-nodpi/ic_launcher_background.png  432x432, the adaptive icon's
//       background layer: colour + seigaiha + grain (vector drawables can't do grain)
//   design/icon/senrigan-icon-512.png   the whole icon, 512x512, for a store listing later
//   review/icon-*.png                   previews with the round and squircle masks (gitignored)
// The foreground (eye) is a vector drawable: res/drawable/ic_launcher_foreground.xml.
// Run from the repo root: java tools/icon/IconRender.java
import java.awt.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.Random;
import javax.imageio.ImageIO;

public class IconRender {
    // Lantern (design/icon.md › Palettes)
    static final Color BG = new Color(0x1c2a4f), LINE = new Color(0x26375f), EYE = new Color(0xf6f0e2),
        SKY = new Color(0x5d86c6), SUN = new Color(0xec5a3e), MTN = new Color(0x1a2d63), SNOW = new Color(0xeef3fb),
        WATER = new Color(0x2d4e91), RIPPLE = new Color(0xf2c14e), INK = new Color(0x0d1530);

    public static void main(String[] args) throws Exception {
        BufferedImage bg = background(432);
        write(bg, "app/src/main/res/drawable-nodpi/ic_launcher_background.png");
        // Whole icon: the central 72 units (the adaptive icon's visible area), full bleed.
        BufferedImage store = composite(512, 18, 72);
        write(store, "design/icon/senrigan-icon-512.png");
        new File("review").mkdirs();
        BufferedImage preview = composite(192, 18, 72);
        write(mask(preview, false), "review/icon-round.png");
        write(mask(preview, true), "review/icon-squircle.png");
        write(mask(composite(48, 18, 72), false), "review/icon-round-48.png");
    }

    /** The background layer over 108 units at [px] pixels. */
    static BufferedImage background(int px) {
        double s = px / 108.0;
        BufferedImage img = new BufferedImage(px, px, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        aa(g);
        g.setColor(BG);
        g.fillRect(0, 0, px, px);
        // Seigaiha: a 14x7 tile, each drawn clipped to its tile (as an SVG pattern), circles in order.
        double[][] centres = {{7, 7}, {0, 0}, {14, 0}};
        double[] radii = {7, 4.5, 2};
        g.setStroke(new BasicStroke((float) (0.8 * s)));
        for (int ty = -1; ty * 7 < 108; ty++) for (int tx = -1; tx * 14 < 108; tx++) {
            double ox = tx * 14, oy = ty * 7;
            Shape old = g.getClip();
            g.setClip(new Rectangle2D.Double(ox * s, oy * s, 14 * s, 7 * s));
            for (double[] c : centres) for (double r : radii) {
                Ellipse2D e = new Ellipse2D.Double((ox + c[0] - r) * s, (oy + c[1] - r) * s, 2 * r * s, 2 * r * s);
                g.setColor(BG); g.fill(e);
                g.setColor(LINE); g.draw(e);
            }
            g.setClip(old);
        }
        g.dispose();
        grain(img, s);
        return img;
    }

    /**
     * The canvas's grain: fractal noise (base frequency 0.9 per unit, 2 octaves) turned into black
     * with alpha clamp(0.9 - 1.4 * noise), the layer at 18% opacity. Value noise stands in for
     * feTurbulence; a fixed seed keeps the PNG stable.
     */
    static void grain(BufferedImage img, double s) {
        int w = img.getWidth(), h = img.getHeight();
        Random rnd = new Random(7);
        double[][] oct1 = lattice(rnd, w, h, s / 0.9), oct2 = lattice(rnd, w, h, s / 1.8);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            double n = 0.6 * sample(oct1, x, y, s / 0.9) + 0.4 * sample(oct2, x, y, s / 1.8);
            double a = Math.max(0, Math.min(1, 0.9 - 1.4 * n)) * 0.18;
            int c = img.getRGB(x, y);
            int r = (int) Math.round(((c >> 16) & 255) * (1 - a)), gg = (int) Math.round(((c >> 8) & 255) * (1 - a)), b = (int) Math.round((c & 255) * (1 - a));
            img.setRGB(x, y, 0xff000000 | (r << 16) | (gg << 8) | b);
        }
    }

    static double[][] lattice(Random rnd, int w, int h, double cell) {
        int gw = (int) Math.ceil(w / cell) + 2, gh = (int) Math.ceil(h / cell) + 2;
        double[][] v = new double[gh][gw];
        for (double[] row : v) for (int i = 0; i < gw; i++) row[i] = rnd.nextDouble();
        return v;
    }

    static double sample(double[][] v, int x, int y, double cell) {
        double fx = x / cell, fy = y / cell;
        int ix = (int) fx, iy = (int) fy;
        double tx = smooth(fx - ix), ty = smooth(fy - iy);
        double a = v[iy][ix] * (1 - tx) + v[iy][ix + 1] * tx, b = v[iy + 1][ix] * (1 - tx) + v[iy + 1][ix + 1] * tx;
        return a * (1 - ty) + b * ty;
    }

    static double smooth(double t) { return t * t * (3 - 2 * t); }

    /** Background plus the eye, showing [size] units from [origin] at [px] pixels. */
    static BufferedImage composite(int px, double origin, double size) {
        double s = px / size;
        BufferedImage bg = background((int) Math.round(108 * s));
        BufferedImage img = new BufferedImage(px, px, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        aa(g);
        g.drawImage(bg, (int) Math.round(-origin * s), (int) Math.round(-origin * s), null);
        g.translate(-origin * s, -origin * s);
        g.scale(s, s);
        Path2D eye = new Path2D.Double();
        eye.moveTo(24, 56); eye.quadTo(54, 22, 84, 56); eye.quadTo(54, 90, 24, 56); eye.closePath();
        g.setColor(EYE); g.fill(eye);
        Shape iris = new Ellipse2D.Double(41, 43, 26, 26);
        Shape old = g.getClip();
        g.clip(iris);
        g.setColor(SKY); g.fill(new Rectangle2D.Double(40, 42, 28, 28));
        g.setColor(SUN); g.fill(new Ellipse2D.Double(62 - 2.6, 49.5 - 2.6, 5.2, 5.2));
        g.setColor(MTN); g.fill(poly(40, 61, 51, 49, 54.5, 52, 57, 49.5, 68, 61));
        g.setColor(SNOW); g.fill(poly(48.5, 51.9, 51, 49, 54.5, 52, 57, 49.5, 59.4, 52.3, 56.8, 51.8, 54.6, 53.8, 51.3, 51.9));
        g.setColor(WATER); g.fill(new Rectangle2D.Double(40, 61, 28, 9));
        g.setColor(RIPPLE);
        g.setStroke(new BasicStroke(0.8f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(new Line2D.Double(45, 63.2, 53, 63.2));
        g.draw(new Line2D.Double(56, 65.4, 64, 65.4));
        g.draw(new Line2D.Double(47, 67.6, 58, 67.6));
        g.setClip(old);
        g.setColor(INK);
        g.setStroke(new BasicStroke(2f));
        g.draw(iris);
        g.setStroke(new BasicStroke(3f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.draw(eye);
        g.dispose();
        return img;
    }

    static Path2D poly(double... xy) {
        Path2D p = new Path2D.Double();
        p.moveTo(xy[0], xy[1]);
        for (int i = 2; i < xy.length; i += 2) p.lineTo(xy[i], xy[i + 1]);
        p.closePath();
        return p;
    }

    /** A launcher-style mask: a circle, or a squircle (superellipse, n = 4). */
    static BufferedImage mask(BufferedImage src, boolean squircle) {
        int px = src.getWidth();
        BufferedImage out = new BufferedImage(px, px, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = out.createGraphics();
        aa(g);
        Shape m;
        if (!squircle) m = new Ellipse2D.Double(0, 0, px, px);
        else {
            Path2D p = new Path2D.Double();
            double r = px / 2.0;
            for (int i = 0; i <= 360; i++) {
                double t = Math.toRadians(i), c = Math.cos(t), sn = Math.sin(t);
                double x = r + r * Math.signum(c) * Math.pow(Math.abs(c), 0.5), y = r + r * Math.signum(sn) * Math.pow(Math.abs(sn), 0.5);
                if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
            }
            p.closePath();
            m = p;
        }
        g.setClip(m);
        g.drawImage(src, 0, 0, null);
        g.dispose();
        return out;
    }

    static void aa(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
    }

    static void write(BufferedImage img, String path) throws Exception {
        File f = new File(path);
        f.getParentFile().mkdirs();
        ImageIO.write(img, "png", f);
        System.out.println(path + " " + img.getWidth() + "x" + img.getHeight() + " " + f.length() / 1024 + " KB");
    }
}
