import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;

/**
 * Image chores around a blog motive, using only the JDK (the sandbox has no Pillow or ImageMagick).
 * Run as a single-file program: `java MotiveImages.java <command> ...`
 *
 * - `thumb <full.png> <thumb.png> [width height]` - scales the image to cover the box and crops its centre;
 *   the blog's thumbnails are 286x160
 * - `preview <in> <out.jpg> <maxSide>` - a scaled-down JPEG copy, small enough to look at
 * - `sheet <out.jpg> <img>...` - a labelled contact sheet (two columns) of the candidates
 * - `size <img>...` - prints the pixel size of each image
 */
public class MotiveImages {

	/**
	 * Dispatches to the command named by the first argument; prints the usage and exits with 2 for anything else.
	 *
	 * @param args the command followed by its arguments
	 * @throws IOException when an image cannot be read or written
	 */
	public static void main(String[] args) throws IOException {
		if (args.length == 0) {
			usage();
			return;
		}
		switch (args[0]) {
			case "thumb" -> thumb(args);
			case "preview" -> preview(args);
			case "sheet" -> sheet(args);
			case "size" -> size(args);
			default -> usage();
		}
	}

	/**
	 * Prints the command synopsis to stderr and terminates the JVM with exit code 2.
	 */
	private static void usage() {
		System.err.println("usage: thumb <full.png> <thumb.png> [w h] | preview <in> <out.jpg> <maxSide>"
			+ " | sheet <out.jpg> <img>... | size <img>...");
		System.exit(2);
	}

	/**
	 * Reads an image, failing loudly when the file is not an image ImageIO can decode.
	 *
	 * @param path the image file
	 * @return the decoded image
	 * @throws IOException when the file cannot be read or decoded
	 */
	private static BufferedImage read(String path) throws IOException {
		final BufferedImage image = ImageIO.read(new File(path));
		if (image == null) {
			throw new IOException("Not a readable image: " + path);
		}
		return image;
	}

	/**
	 * Draws the image into a new one of the given size with bicubic interpolation.
	 *
	 * @param in     the source image
	 * @param width  the target width
	 * @param height the target height
	 * @param type   the `BufferedImage` type of the result
	 * @return the scaled copy
	 */
	private static BufferedImage scaled(BufferedImage in, int width, int height, int type) {
		final BufferedImage out = new BufferedImage(width, height, type);
		final Graphics2D g = out.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
		g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
		g.drawImage(in, 0, 0, width, height, null);
		g.dispose();
		return out;
	}

	/**
	 * Writes a thumbnail: scales the image so it covers the box, then crops the centre of the box out of it.
	 *
	 * @param args `thumb <full.png> <thumb.png> [width height]`; the box defaults to 286x160
	 * @throws IOException when an image cannot be read or written
	 */
	private static void thumb(String[] args) throws IOException {
		if (args.length != 3 && args.length != 5) {
			usage();
		}
		final BufferedImage in = read(args[1]);
		final int width = args.length == 5 ? Integer.parseInt(args[3]) : 286;
		final int height = args.length == 5 ? Integer.parseInt(args[4]) : 160;
		// the larger of the two ratios makes the scaled image cover the whole box
		final double scale = Math.max((double) width / in.getWidth(), (double) height / in.getHeight());
		final int scaledWidth = (int) Math.ceil(in.getWidth() * scale);
		final int scaledHeight = (int) Math.ceil(in.getHeight() * scale);
		final BufferedImage cover = scaled(in, scaledWidth, scaledHeight, BufferedImage.TYPE_INT_RGB);
		final BufferedImage crop = cover.getSubimage(
			(scaledWidth - width) / 2, (scaledHeight - height) / 2, width, height
		);
		// copy the sub-image so the PNG holds only the cropped pixels, not the shared raster of the cover
		final BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		final Graphics2D g = out.createGraphics();
		g.drawImage(crop, 0, 0, null);
		g.dispose();
		ImageIO.write(out, "png", new File(args[2]));
		System.out.println(
			args[1] + " " + in.getWidth() + "x" + in.getHeight() + " -> " + args[2] + " " + width + "x" + height
		);
	}

	/**
	 * Writes a JPEG copy whose longer side is at most `maxSide`; a smaller image keeps its size.
	 *
	 * @param args `preview <in> <out.jpg> <maxSide>`
	 * @throws IOException when an image cannot be read or written
	 */
	private static void preview(String[] args) throws IOException {
		final BufferedImage in = read(args[1]);
		final int maxSide = Integer.parseInt(args[3]);
		final double scale = Math.min(1.0, (double) maxSide / Math.max(in.getWidth(), in.getHeight()));
		final int width = (int) Math.round(in.getWidth() * scale);
		final int height = (int) Math.round(in.getHeight() * scale);
		ImageIO.write(scaled(in, width, height, BufferedImage.TYPE_INT_RGB), "jpg", new File(args[2]));
		System.out.println(args[1] + " " + in.getWidth() + "x" + in.getHeight() + " -> " + width + "x" + height);
	}

	/**
	 * Writes a contact sheet: the images in two columns of 800 px wide cells, each labelled "N. file name" in the
	 * order they were given.
	 *
	 * @param args `sheet <out.jpg> <img>...`
	 * @throws IOException when an image cannot be read or written
	 */
	private static void sheet(String[] args) throws IOException {
		final int cellWidth = 800;
		final int labelHeight = 36;
		final int gap = 12;
		final int columns = 2;
		final int count = args.length - 2;
		final BufferedImage[] cells = new BufferedImage[count];
		int cellHeight = 0;
		for (int i = 0; i < count; i++) {
			final BufferedImage in = read(args[i + 2]);
			final int height = (int) Math.round(in.getHeight() * (double) cellWidth / in.getWidth());
			cells[i] = scaled(in, cellWidth, height, BufferedImage.TYPE_INT_RGB);
			cellHeight = Math.max(cellHeight, height);
		}
		final int rows = (count + columns - 1) / columns;
		final int width = columns * cellWidth + (columns + 1) * gap;
		final int height = rows * (cellHeight + labelHeight) + (rows + 1) * gap;
		final BufferedImage out = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
		final Graphics2D g = out.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
		g.setColor(new Color(0x14, 0x12, 0x2b));
		g.fillRect(0, 0, width, height);
		g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 22));
		g.setColor(Color.WHITE);
		for (int i = 0; i < count; i++) {
			final int x = gap + (i % columns) * (cellWidth + gap);
			final int y = gap + (i / columns) * (cellHeight + labelHeight + gap);
			final String name = new File(args[i + 2]).getName().replaceFirst("\\.[^.]+$", "");
			g.drawString((i + 1) + ". " + name, x, y + 26);
			g.drawImage(cells[i], x, y + labelHeight, null);
		}
		g.dispose();
		ImageIO.write(out, "jpg", new File(args[1]));
		System.out.println("sheet " + width + "x" + height + " -> " + args[1]);
	}

	/**
	 * Prints the pixel size of each image.
	 *
	 * @param args `size <img>...`
	 * @throws IOException when an image cannot be read
	 */
	private static void size(String[] args) throws IOException {
		for (int i = 1; i < args.length; i++) {
			final BufferedImage in = read(args[i]);
			System.out.println(args[i] + " " + in.getWidth() + "x" + in.getHeight());
		}
	}
}
