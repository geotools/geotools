/*
 *    GeoTools - The Open Source Java GIS Toolkit
 *    http://geotools.org
 *
 *    (C) 2001-2016, Open Source Geospatial Foundation (OSGeo)
 *
 *    This library is free software; you can redistribute it and/or
 *    modify it under the terms of the GNU Lesser General Public
 *    License as published by the Free Software Foundation;
 *    version 2.1 of the License.
 *
 *    This library is distributed in the hope that it will be useful,
 *    but WITHOUT ANY WARRANTY; without even the implied warranty of
 *    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 *    Lesser General Public License for more details.
 */
package org.geotools.image.util;

import it.geosolutions.imageio.imageioimpl.EnhancedImageReadParam;
import java.awt.Color;
import java.awt.Dimension;
import java.awt.Rectangle;
import java.awt.RenderingHints;
import java.awt.Transparency;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.DataBufferByte;
import java.awt.image.DataBufferDouble;
import java.awt.image.DataBufferFloat;
import java.awt.image.DataBufferInt;
import java.awt.image.DataBufferShort;
import java.awt.image.DataBufferUShort;
import java.awt.image.IndexColorModel;
import java.awt.image.MultiPixelPackedSampleModel;
import java.awt.image.RenderedImage;
import java.awt.image.SampleModel;
import java.awt.image.WritableRaster;
import java.awt.image.WritableRenderedImage;
import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.text.MessageFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.eclipse.imagen.BorderExtender;
import org.eclipse.imagen.BorderExtenderCopy;
import org.eclipse.imagen.BorderExtenderReflect;
import org.eclipse.imagen.ImageLayout;
import org.eclipse.imagen.ImageN;
import org.eclipse.imagen.Interpolation;
import org.eclipse.imagen.NotAColorSpace;
import org.eclipse.imagen.OpImage;
import org.eclipse.imagen.PlanarImage;
import org.eclipse.imagen.ROI;
import org.eclipse.imagen.RasterFactory;
import org.eclipse.imagen.RenderedImageAdapter;
import org.eclipse.imagen.RenderedOp;
import org.eclipse.imagen.WritableRenderedImageAdapter;
import org.eclipse.imagen.media.imageread.ImageReadDescriptor;
import org.eclipse.imagen.media.util.Rational;
import org.eclipse.imagen.media.utilities.ImageLayout2;
import org.geotools.api.geometry.BoundingBox;
import org.geotools.api.metadata.extent.GeographicBoundingBox;
import org.geotools.geometry.GeneralBounds;
import org.geotools.geometry.jts.ReferencedEnvelope;
import org.geotools.image.ImageWorker;
import org.geotools.metadata.i18n.ErrorKeys;
import org.geotools.referencing.crs.DefaultGeographicCRS;
import org.geotools.util.Classes;
import org.geotools.util.Utilities;
import org.geotools.util.factory.Hints;
import org.geotools.util.logging.Logging;

/**
 * A set of static methods working on images. Some of those methods are useful, but not really rigorous. This is why
 * they do not appear in any "official" package, but instead in this private one.
 *
 * <p><strong>Do not rely on this API!</strong>
 *
 * <p>It may change in incompatible way in any future version.
 *
 * @since 2.0
 * @version $Id$
 * @author Martin Desruisseaux (IRD)
 * @author Simone Giannecchini, GeoSolutions
 */
public final class ImageUtilities {

    public static final double[][] RGB_TO_GRAY_MATRIX = {{0.114, 0.587, 0.299, 0}};

    public static final double[][] RGBA_TO_GRAY_MATRIX = {{0.114, 0.587, 0.299, 0, 0}};

    static final Logger LOGGER = Logging.getLogger(ImageUtilities.class);

    /** {@code true} if ImageN media lib is available. */
    private static final boolean mediaLibAvailable;

    static {

        // do we wrappers at hand?
        Class<?> mediaLibImage = null;
        try {
            mediaLibImage = Class.forName("com.sun.medialib.mlib.Image");
        } catch (ClassNotFoundException e) {
        }
        boolean mediaLib = mediaLibImage != null;

        // now check if we either wanted to disable explicitly and if we installed the native libs
        if (mediaLib) {

            try {
                // explicit disable
                mediaLib = !Boolean.getBoolean("org.eclipse.imagen.media.disableMediaLib");

                // native libs installed
                if (mediaLib) {
                    final Class<?> mImage = mediaLibImage;
                    try {
                        // get the method
                        Method method = mImage.getDeclaredMethod("isAvailable");
                        // invoke
                        final Object o = mImage.getDeclaredConstructor().newInstance();
                        mediaLib = (Boolean) method.invoke(o);
                    } catch (Throwable e) {
                        mediaLib = false;
                    }
                }
            } catch (Throwable e) {
                // Because the property org.eclipse.imagen.media.disableMediaLib isn't
                // defined as public, the users shouldn't know it.  In most of
                // the cases, it isn't defined, and thus no access permission
                // is granted to it in the policy file.  When ImageN is utilized in
                // a security environment, AccessControlException will be thrown.
                // In this case, we suppose that the users would like to use
                // medialib accelaration.  So, the medialib won't be disabled.

                // The fix of 4531501

                mediaLib = false;
            }
        }

        mediaLibAvailable = mediaLib;
    }

    /** {@link RenderingHints} used to prevent {@link JAI} operations from expanding {@link IndexColorModel}s. */
    public static final RenderingHints DONT_REPLACE_INDEX_COLOR_MODEL =
            new RenderingHints(ImageN.KEY_REPLACE_INDEX_COLOR_MODEL, Boolean.FALSE);

    /** {@link RenderingHints} used to force {@link JAI} operations to expand {@link IndexColorModel}s. */
    public static final RenderingHints REPLACE_INDEX_COLOR_MODEL =
            new RenderingHints(ImageN.KEY_REPLACE_INDEX_COLOR_MODEL, Boolean.TRUE);

    /** {@link RenderingHints} for requesting Nearest Neighbor intepolation. */
    public static final RenderingHints NN_INTERPOLATION_HINT =
            new RenderingHints(ImageN.KEY_INTERPOLATION, Interpolation.getInstance(Interpolation.INTERP_NEAREST));

    /** {@link RenderingHints} for avoiding caching of {@link JAI} {@link RenderedOp}s. */
    public static final RenderingHints NOCACHE_HINT = new RenderingHints(ImageN.KEY_TILE_CACHE, null);

    /**
     * Cached instance of a {@link RenderingHints} for controlling border extension on {@link JAI} operations. It
     * contains an instance of a {@link BorderExtenderCopy}.
     */
    public static final RenderingHints EXTEND_BORDER_BY_COPYING =
            new RenderingHints(ImageN.KEY_BORDER_EXTENDER, BorderExtender.createInstance(BorderExtender.BORDER_COPY));

    /**
     * Cached instance of a {@link RenderingHints} for controlling border extension on {@link JAI} operations. It
     * contains an instance of a {@link BorderExtenderReflect}.
     */
    public static final RenderingHints EXTEND_BORDER_BY_REFLECT = new RenderingHints(
            ImageN.KEY_BORDER_EXTENDER, BorderExtender.createInstance(BorderExtender.BORDER_REFLECT));

    /**
     * The default tile size. This default tile size can be overridden with a call to {@link JAI#setDefaultTileSize}.
     */
    private static final Dimension GEOTOOLS_DEFAULT_TILE_SIZE = new Dimension(512, 512);

    /** The minimum tile size. */
    private static final int GEOTOOLS_MIN_TILE_SIZE = 256;

    /**
     * Maximum tile width or height before to consider a tile as a stripe. It tile width or height are smaller or equals
     * than this size, then the image will be retiled. That is done because there are many formats that use stripes as
     * an alternative to tiles, an example is tiff. A stripe can be a performance black hole, users can have stripes as
     * large as 20000 columns x 8 rows. If we just want to see a chunk of 512x512, this is a lot of uneeded data to
     * load.
     */
    private static final int STRIPE_SIZE = 64;

    /** List of valid names. Note: the "Optimal" type is not implemented because currently not provided by ImageN. */
    public static final String[] INTERPOLATION_NAMES = {
        "Nearest", // ImageN name
        "NearestNeighbor", // OpenGIS name
        "Bilinear",
        "Bicubic",
        "Bicubic2" // Not in OpenGIS specification.
    };

    /** Interpolation types (provided by Java Advanced Imaging) for {@link #INTERPOLATION_NAMES}. */
    public static final int[] INTERPOLATION_TYPES = {
        Interpolation.INTERP_NEAREST,
        Interpolation.INTERP_NEAREST,
        Interpolation.INTERP_BILINEAR,
        Interpolation.INTERP_BICUBIC,
        Interpolation.INTERP_BICUBIC_2
    };

    public static final BorderExtender DEFAULT_BORDER_EXTENDER =
            BorderExtender.createInstance(BorderExtender.BORDER_COPY);

    public static final RenderingHints BORDER_EXTENDER_HINTS =
            new RenderingHints(ImageN.KEY_BORDER_EXTENDER, DEFAULT_BORDER_EXTENDER);

    public static final String DIRECT_KAKADU_PLUGIN = "it.geosolutions.imageio.plugins.jp2k.JP2KKakaduImageReader";

    // FORMULAE FOR FORWARD MAP are derived as follows
    //     Nearest
    //        Minimum:
    //            srcMin = floor ((dstMin + 0.5 - trans) / scale)
    //            srcMin <= (dstMin + 0.5 - trans) / scale < srcMin + 1
    //            srcMin*scale <= dstMin + 0.5 - trans < (srcMin + 1)*scale
    //            srcMin*scale - 0.5 + trans
    //                       <= dstMin < (srcMin + 1)*scale - 0.5 + trans
    //            Let A = srcMin*scale - 0.5 + trans,
    //            Let B = (srcMin + 1)*scale - 0.5 + trans
    //
    //            dstMin = ceil(A)
    //
    //        Maximum:
    //            Note that srcMax is defined to be srcMin + dimension - 1
    //            srcMax = floor ((dstMax + 0.5 - trans) / scale)
    //            srcMax <= (dstMax + 0.5 - trans) / scale < srcMax + 1
    //            srcMax*scale <= dstMax + 0.5 - trans < (srcMax + 1)*scale
    //            srcMax*scale - 0.5 + trans
    //                       <= dstMax < (srcMax+1) * scale - 0.5 + trans
    //            Let float A = (srcMax + 1) * scale - 0.5 + trans
    //
    //            dstMax = floor(A), if floor(A) < A, else
    //            dstMax = floor(A) - 1
    //            OR dstMax = ceil(A - 1)
    //
    //     Other interpolations
    //
    //        First the source should be shrunk by the padding that is
    //        required for the particular interpolation. Then the
    //        shrunk source should be forward mapped as follows:
    //
    //        Minimum:
    //            srcMin = floor (((dstMin + 0.5 - trans)/scale) - 0.5)
    //            srcMin <= ((dstMin + 0.5 - trans)/scale) - 0.5 < srcMin+1
    //            (srcMin+0.5)*scale <= dstMin+0.5-trans <
    //                                                  (srcMin+1.5)*scale
    //            (srcMin+0.5)*scale - 0.5 + trans
    //                       <= dstMin < (srcMin+1.5)*scale - 0.5 + trans
    //            Let A = (srcMin+0.5)*scale - 0.5 + trans,
    //            Let B = (srcMin+1.5)*scale - 0.5 + trans
    //
    //            dstMin = ceil(A)
    //
    //        Maximum:
    //            srcMax is defined as srcMin + dimension - 1
    //            srcMax = floor (((dstMax + 0.5 - trans) / scale) - 0.5)
    //            srcMax <= ((dstMax + 0.5 - trans)/scale) - 0.5 < srcMax+1
    //            (srcMax+0.5)*scale <= dstMax + 0.5 - trans <
    //                                                   (srcMax+1.5)*scale
    //            (srcMax+0.5)*scale - 0.5 + trans
    //                       <= dstMax < (srcMax+1.5)*scale - 0.5 + trans
    //            Let float A = (srcMax+1.5)*scale - 0.5 + trans
    //
    //            dstMax = floor(A), if floor(A) < A, else
    //            dstMax = floor(A) - 1
    //            OR dstMax = ceil(A - 1)
    //
    public static final float RATIONAL_TOLERANCE = 0.000001F;

    /** Do not allow creation of instances of this class. */
    private ImageUtilities() {}

    /**
     * Suggests an {@link ImageLayout} for the specified image. All parameters are initially set equal to those of the
     * given {@link RenderedImage}, and then the {@linkplain #toTileSize tile size is updated according the image size}.
     * This method never returns {@code null}.
     */
    public static ImageLayout getImageLayout(final RenderedImage image) {
        return getImageLayout(image, true);
    }

    /**
     * Returns an {@link ImageLayout} for the specified image. If {@code initToImage} is {@code true}, then all
     * parameters are initially set equal to those of the given {@link RenderedImage} and the returned layout is never
     * {@code null} (except if the image is null).
     */
    private static ImageLayout getImageLayout(final RenderedImage image, final boolean initToImage) {
        if (image == null) {
            return null;
        }
        ImageLayout layout = initToImage ? new ImageLayout(image) : null;
        if ((image.getNumXTiles() == 1 || image.getTileWidth() < STRIPE_SIZE)
                && (image.getNumYTiles() == 1 || image.getTileHeight() < STRIPE_SIZE)) {
            // If the image was already tiled, reuse the same tile size.
            // Otherwise, compute default tile size.  If a default tile
            // size can't be computed, it will be left unset.
            if (layout != null) {
                layout = layout.unsetTileLayout();
            }
            Dimension defaultSize = ImageN.getDefaultTileSize();
            if (defaultSize == null) {
                defaultSize = GEOTOOLS_DEFAULT_TILE_SIZE;
            }
            int sw = toTileSize(image.getWidth(), defaultSize.width);
            int sh = toTileSize(image.getHeight(), defaultSize.height);
            boolean smallTileWidth = image.getTileWidth() <= STRIPE_SIZE;
            boolean smallTileHeight = image.getTileHeight() < STRIPE_SIZE;
            if (sw != 0 || sh != 0 || smallTileHeight || smallTileWidth) {
                if (layout == null) {
                    layout = new ImageLayout();
                }
                if (sw != 0) {
                    layout = layout.setTileWidth(sw);
                    layout.setTileGridXOffset(image.getMinX());
                } else if (smallTileWidth) {
                    layout = layout.setTileWidth(defaultSize.width);
                } else {
                    layout = layout.setTileWidth(image.getTileWidth());
                }
                if (sh != 0) {
                    layout = layout.setTileHeight(sh);
                    layout.setTileGridYOffset(image.getMinY());
                } else if (smallTileHeight) {
                    layout = layout.setTileHeight(defaultSize.height);
                } else {
                    layout = layout.setTileHeight(image.getTileHeight());
                }
            }
        }
        return layout;
    }

    /**
     * Suggests a set of {@link RenderingHints} for the specified image. The rendering hints may include the following
     * parameters:
     *
     * <ul>
     *   <li>{@link JAI#KEY_IMAGE_LAYOUT} with a proposed tile size.
     * </ul>
     *
     * This method may returns {@code null} if no rendering hints is proposed.
     */
    public static RenderingHints getRenderingHints(final RenderedImage image) {
        final ImageLayout layout = getImageLayout(image, false);
        return layout != null ? new RenderingHints(ImageN.KEY_IMAGE_LAYOUT, layout) : null;
    }

    /**
     * Suggests a tile size for the specified image size. On input, {@code size} is the image's size. On output, it is
     * the tile size. This method write the result directly in the supplied object and returns {@code size} for
     * convenience.
     *
     * <p>This method it aimed to computing a tile size such that the tile grid would have overlapped the image bound in
     * order to avoid having tiles crossing the image bounds and being therefore partially empty. This method will never
     * returns a tile size smaller than {@value ImageUtilities#GEOTOOLS_MIN_TILE_SIZE}. If this method can't suggest a
     * size, then it left the corresponding {@code size} field ({@link Dimension#width width} or {@link Dimension#height
     * height}) unchanged.
     *
     * <p>The {@link Dimension#width width} and {@link Dimension#height height} fields are processed independently in
     * the same way. The following discussion use the {@code width} field as an example.
     *
     * <p>This method inspects different tile sizes close to the {@linkplain JAI#getDefaultTileSize() default tile
     * size}. Lets {@code width} be the default tile width. Values are tried in the following order: {@code width},
     * {@code width+1}, {@code width-1}, {@code width+2}, {@code width-2}, {@code width+3}, {@code width-3},
     * <cite>etc.</cite> until one of the following happen:
     *
     * <p>
     *
     * <ul>
     *   <li>A suitable tile size is found. More specifically, a size is found which is a dividor of the specified image
     *       size, and is the closest one of the default tile size. The {@link Dimension} field ({@code width} or
     *       {@code height}) is set to this value.
     *   <li>An arbitrary limit (both a minimum and a maximum tile size) is reached. In this case, this method
     *       <strong>may</strong> set the {@link Dimension} field to a value that maximize the remainder of <var>image
     *       size</var> / <var>tile size</var> (in other words, the size that left as few empty pixels as possible).
     * </ul>
     */
    public static Dimension toTileSize(final Dimension size) {
        Dimension defaultSize = ImageN.getDefaultTileSize();
        if (defaultSize == null) {
            defaultSize = GEOTOOLS_DEFAULT_TILE_SIZE;
        }
        int s;
        if ((s = toTileSize(size.width, defaultSize.width)) != 0) size.width = s;
        if ((s = toTileSize(size.height, defaultSize.height)) != 0) size.height = s;
        return size;
    }

    /**
     * Suggests a tile size close to {@code tileSize} for the specified {@code imageSize}. This method it aimed to
     * computing a tile size such that the tile grid would have overlapped the image bound in order to avoid having
     * tiles crossing the image bounds and being therefore partially empty. This method will never returns a tile size
     * smaller than {@value #GEOTOOLS_MIN_TILE_SIZE}. If this method can't suggest a size, then it returns 0.
     *
     * @param imageSize The image size.
     * @param tileSize The preferred tile size, which is often {@value #GEOTOOLS_DEFAULT_TILE_SIZE}.
     */
    private static int toTileSize(final int imageSize, final int tileSize) {
        final int MAX_TILE_SIZE = Math.min(tileSize * 2, imageSize);
        final int stop = Math.max(tileSize - GEOTOOLS_MIN_TILE_SIZE, MAX_TILE_SIZE - tileSize);
        int sopt = 0; // An "optimal" tile size, to be used if no exact dividor is found.
        int rmax = 0; // The remainder of 'imageSize / sopt'. We will try to maximize this value.
        /*
         * Inspects all tile sizes in the range [GEOTOOLS_MIN_TILE_SIZE .. MAX_TIME_SIZE]. We will begin
         * with a tile size equals to the specified 'tileSize'. Next we will try tile sizes of
         * 'tileSize+1', 'tileSize-1', 'tileSize+2', 'tileSize-2', 'tileSize+3', 'tileSize-3',
         * etc. until a tile size if found suitable.
         *
         * More generally, the loop below tests the 'tileSize+i' and 'tileSize-i' values. The
         * 'stop' constant was computed assuming that MIN_TIME_SIZE < tileSize < MAX_TILE_SIZE.
         * If a tile size is found which is a dividor of the image size, than that tile size (the
         * closest one to 'tileSize') is returned. Otherwise, the loop continue until all values
         * in the range [GEOTOOLS_MIN_TILE_SIZE .. MAX_TIME_SIZE] were tested. In this process, we remind
         * the tile size that gave the greatest reminder (rmax). In other words, this is the tile
         * size with the smallest amount of empty pixels.
         */
        for (int i = 0; i <= stop; i++) {
            int s;
            if ((s = tileSize + i) <= MAX_TILE_SIZE) {
                final int r = imageSize % s;
                if (r == 0) {
                    // Found a size >= to 'tileSize' which is a dividor of image size.
                    return s;
                }
                if (r > rmax) {
                    rmax = r;
                    sopt = s;
                }
            }
            if ((s = tileSize - i) >= GEOTOOLS_MIN_TILE_SIZE) {
                final int r = imageSize % s;
                if (r == 0) {
                    // Found a size <= to 'tileSize' which is a dividor of image size.
                    return s;
                }
                if (r > rmax) {
                    rmax = r;
                    sopt = s;
                }
            }
        }
        /*
         * No dividor were found in the range [GEOTOOLS_MIN_TILE_SIZE .. MAX_TIME_SIZE]. At this point
         * 'sopt' is an "optimal" tile size (the one that left as few empty pixel as possible),
         * and 'rmax' is the amount of non-empty pixels using this tile size. We will use this
         * "optimal" tile size only if it fill at least 75% of the tile. Otherwise, we arbitrarily
         * consider that it doesn't worth to use a "non-standard" tile size. The purpose of this
         * arbitrary test is again to avoid too many small tiles (assuming that
         */
        return rmax >= tileSize - tileSize / 4 ? sopt : 0;
    }

    /**
     * Computes a new {@link ImageLayout} which is the intersection of the specified {@code ImageLayout} and all
     * {@code RenderedImage}s in the supplied list. If the {@link ImageLayout#getMinX minX}, {@link ImageLayout#getMinY
     * minY}, {@link ImageLayout#getWidth width} and {@link ImageLayout#getHeight height} properties are not defined in
     * the {@code layout}, then they will be inherited from the <strong>first</strong> source for consistency with
     * {@link OpImage} constructor.
     *
     * @param layout The original layout. This object will not be modified.
     * @param sources The list of sources {@link RenderedImage}.
     * @return A new {@code ImageLayout}, or the original {@code layout} if no change was needed.
     */
    public static ImageLayout createIntersection(final ImageLayout layout, final List<RenderedImage> sources) {
        ImageLayout result = layout;
        if (result == null) {
            result = new ImageLayout();
        }
        final int n = sources.size();
        if (n != 0) {
            // If layout is not set, OpImage uses the layout of the *first*
            // source image according OpImage constructor javadoc.
            RenderedImage source = sources.get(0);
            int minXL = result.getMinX(source);
            int minYL = result.getMinY(source);
            int maxXL = result.getWidth(source) + minXL;
            int maxYL = result.getHeight(source) + minYL;
            for (RenderedImage renderedImage : sources) {
                source = renderedImage;
                final int minX = source.getMinX();
                final int minY = source.getMinY();
                final int maxX = source.getWidth() + minX;
                final int maxY = source.getHeight() + minY;
                int mask = 0;
                if (minXL < minX) mask |= 1 | 4; // set minX and width
                if (minYL < minY) mask |= 2 | 8; // set minY and height
                if (maxXL > maxX) mask |= 4; // Set width
                if (maxYL > maxY) mask |= 8; // Set height
                if (mask != 0) {
                    if (layout == result) {
                        result = (ImageLayout) layout.clone();
                    }
                    if ((mask & 1) != 0) result.setMinX(minXL = minX);
                    if ((mask & 2) != 0) result.setMinY(minYL = minY);
                    if ((mask & 4) != 0) result.setWidth((maxXL = maxX) - minXL);
                    if ((mask & 8) != 0) result.setHeight((maxYL = maxY) - minYL);
                }
            }
            // If the bounds changed, adjust the tile size.
            if (result != layout) {
                source = sources.get(0);
                if (result.isValid(ImageLayout.TILE_WIDTH_MASK)) {
                    final int oldSize = result.getTileWidth(source);
                    final int newSize = toTileSize(result.getWidth(source), oldSize);
                    if (oldSize != newSize) {
                        result.setTileWidth(newSize);
                    }
                }
                if (result.isValid(ImageLayout.TILE_HEIGHT_MASK)) {
                    final int oldSize = result.getTileHeight(source);
                    final int newSize = toTileSize(result.getHeight(source), oldSize);
                    if (oldSize != newSize) {
                        result.setTileHeight(newSize);
                    }
                }
            }
        }
        return result;
    }

    /**
     * Casts the specified object to an {@link Interpolation object}.
     *
     * @param type The interpolation type as an {@link Interpolation} or a {@link CharSequence} object.
     * @return The interpolation object for the specified type.
     * @throws IllegalArgumentException if the specified interpolation type is not a know one.
     */
    public static Interpolation toInterpolation(final Object type) throws IllegalArgumentException {
        if (type instanceof Interpolation interpolation) {
            return interpolation;
        } else if (type instanceof CharSequence) {
            final String name = type.toString();
            final int length = INTERPOLATION_NAMES.length;
            for (int i = 0; i < length; i++) {
                if (INTERPOLATION_NAMES[i].equalsIgnoreCase(name)) {
                    return Interpolation.getInstance(INTERPOLATION_TYPES[i]);
                }
            }
        }
        throw new IllegalArgumentException(MessageFormat.format(ErrorKeys.UNKNOW_INTERPOLATION_$1, type));
    }

    /**
     * Returns the interpolation name for the specified interpolation object. This method tries to infer the name from
     * the object's class name.
     *
     * @param interp The interpolation object, or {@code null} for "nearest" (which is an other way to say "no
     *     interpolation").
     */
    public static String getInterpolationName(Interpolation interp) {
        if (interp == null) {
            interp = Interpolation.getInstance(Interpolation.INTERP_NEAREST);
        }
        final String prefix = "Interpolation";
        for (Class<?> classe = interp.getClass(); classe != null; classe = classe.getSuperclass()) {
            String name = Classes.getShortName(classe);
            int index = name.lastIndexOf(prefix);
            if (index >= 0) {
                return name.substring(index + prefix.length());
            }
        }
        return Classes.getShortClassName(interp);
    }

    /**
     * Tiles the specified image.
     *
     * @todo Usually, the tiling doesn't need to be performed as a separated operation. The {@link ImageLayout} hint
     *     with tile information can be provided to most ImageN operators. The {@link #getRenderingHints} method
     *     provides such tiling information only if the image was not already tiled, so it should not be a cause of tile
     *     size mismatch in an operation chain. The mean usage for a separated "tile" operation is to tile an image
     *     before to save it on disk in some format supporting tiling.
     * @throws IOException If an I/O operation were required (in order to check if the image were tiled on disk) and
     *     failed.
     * @since 2.3
     */
    public static RenderedOp tileImage(final RenderedOp image) throws IOException {
        // /////////////////////////////////////////////////////////////////////
        //
        // initialization
        //
        // /////////////////////////////////////////////////////////////////////
        final int width = image.getWidth();
        final int height = image.getHeight();
        final int tileHeight = image.getTileHeight();
        final int tileWidth = image.getTileWidth();

        boolean needToTile = false;

        // /////////////////////////////////////////////////////////////////////
        //
        // checking if the image comes directly from an image read operation
        //
        // /////////////////////////////////////////////////////////////////////
        // getting the reader
        final Object o = image.getProperty(ImageReadDescriptor.PROPERTY_NAME_IMAGE_READER);
        if (o instanceof ImageReader reader) {
            if (!reader.isImageTiled(0)) {
                needToTile = true;
            }
        }
        // /////////////////////////////////////////////////////////////////////
        //
        // If the original image has tileW==W &&tileH==H it is untiled.
        //
        // /////////////////////////////////////////////////////////////////////
        if (!needToTile && tileWidth == width && tileHeight <= height) {
            needToTile = true;
        }
        // /////////////////////////////////////////////////////////////////////
        //
        // tiling central.
        //
        // /////////////////////////////////////////////////////////////////////
        if (needToTile) {

            // tiling the original image by providing a suitable layout
            final ImageLayout layout = getImageLayout(image);
            layout.unsetValid(ImageLayout.COLOR_MODEL_MASK | ImageLayout.SAMPLE_MODEL_MASK);

            // changing parameters related to the tiling
            final RenderingHints hints = new RenderingHints(ImageN.KEY_IMAGE_LAYOUT, layout);

            // reading the image
            return new ImageWorker(image)
                    .setRenderingHints(hints)
                    .format(image.getSampleModel().getDataType())
                    .getRenderedOperation();
        }
        return image;
    }

    /**
     * Sets every samples in the given image to the given value. This method is typically used for clearing an image
     * content.
     *
     * @param image The image to fill.
     * @param value The value to to given to every samples.
     */
    public static void fill(final WritableRenderedImage image, final Number value) {
        int y = image.getMinTileY();
        for (int ny = image.getNumYTiles(); --ny >= 0; ) {
            int x = image.getMinTileX();
            for (int nx = image.getNumXTiles(); --nx >= 0; ) {
                final WritableRaster raster = image.getWritableTile(x, y);
                try {
                    fill(raster.getDataBuffer(), value);
                } finally {
                    image.releaseWritableTile(x, y);
                }
            }
        }
    }

    /**
     * Sets the content of all banks in the given data buffer to the specified value. We do not allow setting of
     * different value for invidivual bank because the data buffer "banks" do not necessarly match the image "bands".
     *
     * @param buffer The data buffer to fill.
     * @param value The values to be given to every elements in the data buffer.
     */
    private static void fill(final DataBuffer buffer, final Number value) {
        final int[] offsets = buffer.getOffsets();
        final int size = buffer.getSize();
        if (buffer instanceof DataBufferByte data) {
            final byte n = value.byteValue();
            for (int i = 0; i < offsets.length; i++) {
                final int offset = offsets[i];
                Arrays.fill(data.getData(i), offset, offset + size, n);
            }
        } else if (buffer instanceof DataBufferShort data) {
            final short n = value.shortValue();
            for (int i = 0; i < offsets.length; i++) {
                final int offset = offsets[i];
                Arrays.fill(data.getData(i), offset, offset + size, n);
            }
        } else if (buffer instanceof DataBufferUShort data) {
            final short n = value.shortValue();
            for (int i = 0; i < offsets.length; i++) {
                final int offset = offsets[i];
                Arrays.fill(data.getData(i), offset, offset + size, n);
            }
        } else if (buffer instanceof DataBufferInt data) {
            final int n = value.intValue();
            for (int i = 0; i < offsets.length; i++) {
                final int offset = offsets[i];
                Arrays.fill(data.getData(i), offset, offset + size, n);
            }
        } else if (buffer instanceof DataBufferFloat data) {
            final float n = value.floatValue();
            for (int i = 0; i < offsets.length; i++) {
                final int offset = offsets[i];
                Arrays.fill(data.getData(i), offset, offset + size, n);
            }
        } else if (buffer instanceof DataBufferDouble data) {
            final double n = value.doubleValue();
            for (int i = 0; i < offsets.length; i++) {
                final int offset = offsets[i];
                Arrays.fill(data.getData(i), offset, offset + size, n);
            }
        } else {
            throw new IllegalArgumentException(ErrorKeys.UNSUPPORTED_DATA_TYPE);
        }
    }

    /**
     * Tells me whether or not the native libraries for ImageN are active or not.
     *
     * @return <code>false</code> in case the ImageN native libs are not in the path, <code>true</code> otherwise.
     */
    public static boolean isMediaLibAvailable() {
        return mediaLibAvailable;
    }

    /**
     * Dispose an image with all its ancestors, and the images downstream of it.
     *
     * <p>Sinks are followed only downstream of the image being disposed: once the dispose moves up to a source it does
     * not go back down to the other sinks of that source, which belong to other chains and may still be in use. The
     * shared source itself is disposed, so those chains may have to compute its tiles again (for example a footprint
     * ROI image cached and shared among requests).
     *
     * <p>Every image is disposed once.
     *
     * @param pi the {@link PlanarImage} to dispose.
     */
    @SuppressWarnings("PMD.ForLoopCanBeForeach") // the downstream list grows while it is walked
    public static void disposePlanarImageChain(PlanarImage pi) {
        Utilities.ensureNonNull("PlanarImage", pi);
        // images are marked as visited when found, before being expanded, so none is disposed twice
        Set<PlanarImage> visited = new HashSet<>();

        // the image and everything downstream of it, following the sinks (the image might be in
        // the middle of a chain)
        List<PlanarImage> downstream = new ArrayList<>();
        visited.add(pi);
        downstream.add(pi);
        for (int i = 0; i < downstream.size(); i++) {
            List<?> sinks = downstream.get(i).getSinks();
            if (sinks != null) {
                for (Object sink : sinks) {
                    if (sink instanceof PlanarImage image) {
                        if (visited.add(image)) {
                            downstream.add(image);
                        }
                    } else if (sink instanceof BufferedImage image) {
                        image.flush();
                    }
                }
            }
        }

        // dispose them starting from the farthest downstream, then go up the sources without
        // following sinks anymore
        Deque<PlanarImage> upstream = new ArrayDeque<>();
        for (int i = downstream.size() - 1; i >= 0; i--) {
            disposeAndCollectSources(downstream.get(i), visited, upstream);
        }
        while (!upstream.isEmpty()) {
            disposeAndCollectSources(upstream.poll(), visited, upstream);
        }
    }

    /** Disposes a single image of a chain and queues its sources not visited yet */
    @SuppressWarnings("PMD.CloseResource") // iis.close() is being called explicitly
    private static void disposeAndCollectSources(PlanarImage pi, Set<PlanarImage> visited, Deque<PlanarImage> queue) {
        // dispose the image itself
        disposeSinglePlanarImage(pi);

        // check the image sources
        List<?> sources = pi.getSources();
        if (sources != null) {
            for (Object child : sources) {
                if (child instanceof PlanarImage image) {
                    if (visited.add(image)) {
                        queue.add(image);
                    }
                } else if (child instanceof BufferedImage image) {
                    image.flush();
                }
            }
        }

        // ImageRead might also hold onto a image input stream that we have to close
        if (pi instanceof RenderedOp op) {
            for (Object param : op.getParameterBlock().getParameters()) {
                if (param instanceof ImageInputStream iis) {
                    try {
                        iis.close();
                    } catch (Throwable e) {
                        // fine, we tried
                        if (LOGGER.isLoggable(Level.FINE)) {
                            LOGGER.log(Level.FINE, e.getLocalizedMessage());
                        }
                    }
                } else if (param instanceof ImageReader reader) {
                    reader.dispose();
                }
            }
        }
    }

    /**
     * Relies on the {@link ImageWorker} to mask a certain color from an image.
     *
     * @param transparentColor the {@link Color} to make transparent
     * @param image the {@link RenderedImage} to work on
     * @return a new {@link RenderedImage} where the provided {@link Color} has turned into transparent.
     */
    public static RenderedImage maskColor(final Color transparentColor, final RenderedImage image)
            throws IllegalStateException {
        Utilities.ensureNonNull("image", image);
        if (transparentColor == null) {
            return image;
        }
        final ImageWorker w = new ImageWorker(image);
        if (image.getSampleModel() instanceof MultiPixelPackedSampleModel) {
            w.forceComponentColorModel();
        }
        return w.makeColorTransparent(transparentColor).getRenderedImage();
    }

    public static ImageReadParam cloneImageReadParam(ImageReadParam param) {

        // The ImageReadParam passed in is non-null. As the
        // ImageReadParam class is not Cloneable, if the param
        // class is simply ImageReadParam, then create a new
        // ImageReadParam instance and set all its fields
        // which were set in param. This will eliminate problems
        // with concurrent modification of param for the cases
        // in which there is not a special ImageReadparam used.

        // Create a new ImageReadParam instance.
        EnhancedImageReadParam newParam = new EnhancedImageReadParam();

        // Set all fields which need to be set.

        // IIOParamController field.
        if (param.hasController()) {
            newParam.setController(param.getController());
        }

        // Destination fields.
        newParam.setDestination(param.getDestination());
        if (param.getDestinationType() != null) {
            // Set the destination type only if non-null as the
            // setDestinationType() clears the destination field.
            newParam.setDestinationType(param.getDestinationType());
        }
        newParam.setDestinationBands(param.getDestinationBands());
        newParam.setDestinationOffset(param.getDestinationOffset());

        // Source fields.
        newParam.setSourceBands(param.getSourceBands());
        newParam.setSourceRegion(param.getSourceRegion());
        if (param.getSourceMaxProgressivePass() != Integer.MAX_VALUE) {
            newParam.setSourceProgressivePasses(
                    param.getSourceMinProgressivePass(), param.getSourceNumProgressivePasses());
        }
        if (param.canSetSourceRenderSize()) {
            newParam.setSourceRenderSize(param.getSourceRenderSize());
        }
        newParam.setSourceSubsampling(
                param.getSourceXSubsampling(),
                param.getSourceYSubsampling(),
                param.getSubsamplingXOffset(),
                param.getSubsamplingYOffset());

        // check if need to copy extra parameters
        if (param instanceof EnhancedImageReadParam readParam) {
            newParam.setBands(readParam.getBands());
        }

        // Replace the local variable with the new ImageReadParam.
        return newParam;
    }

    public static Rectangle2D layoutHelper(
            RenderedImage source, float scaleX, float scaleY, float transX, float transY, Interpolation interp) {

        // Represent the scale factors as Rational numbers.
        // Since a value of 1.2 is represented as 1.200001 which
        // throws the forward/backward mapping in certain situations.
        // Convert the scale and translation factors to Rational numbers
        Rational scaleXRational = Rational.approximate(scaleX, RATIONAL_TOLERANCE);
        Rational scaleYRational = Rational.approximate(scaleY, RATIONAL_TOLERANCE);

        long scaleXRationalNum = scaleXRational.num;
        long scaleXRationalDenom = scaleXRational.denom;
        long scaleYRationalNum = scaleYRational.num;
        long scaleYRationalDenom = scaleYRational.denom;

        Rational transXRational = Rational.approximate(transX, RATIONAL_TOLERANCE);
        Rational transYRational = Rational.approximate(transY, RATIONAL_TOLERANCE);

        long transXRationalNum = transXRational.num;
        long transXRationalDenom = transXRational.denom;
        long transYRationalNum = transYRational.num;
        long transYRationalDenom = transYRational.denom;

        int x0 = source.getMinX();
        int y0 = source.getMinY();
        int w = source.getWidth();
        int h = source.getHeight();

        // Variables to store the calculated destination upper left coordinate

        // Variables to store the calculated destination bottom right
        // coordinate

        // Start calculations for destination

        long dx0Num = x0;
        long dx0Denom = 1;

        long dy0Num = y0;
        long dy0Denom = 1;

        // Formula requires srcMaxX + 1 = (x0 + w - 1) + 1 = x0 + w
        long dx1Num = (long) x0 + w;
        long dx1Denom = 1;

        // Formula requires srcMaxY + 1 = (y0 + h - 1) + 1 = y0 + h
        long dy1Num = (long) y0 + h;
        long dy1Denom = 1;

        dx0Num *= scaleXRationalNum;
        dx0Denom *= scaleXRationalDenom;

        dy0Num *= scaleYRationalNum;
        dy0Denom *= scaleYRationalDenom;

        dx1Num *= scaleXRationalNum;
        dx1Denom *= scaleXRationalDenom;

        dy1Num *= scaleYRationalNum;
        dy1Denom *= scaleYRationalDenom;

        // Equivalent to subtracting 0.5
        dx0Num = 2 * dx0Num - dx0Denom;
        dx0Denom *= 2;

        dy0Num = 2 * dy0Num - dy0Denom;
        dy0Denom *= 2;

        // Equivalent to subtracting 1.5
        dx1Num = 2 * dx1Num - 3 * dx1Denom;
        dx1Denom *= 2;

        dy1Num = 2 * dy1Num - 3 * dy1Denom;
        dy1Denom *= 2;

        // Adding translation factors

        // Equivalent to float dx0 += transX
        dx0Num = dx0Num * transXRationalDenom + transXRationalNum * dx0Denom;
        dx0Denom *= transXRationalDenom;

        // Equivalent to float dy0 += transY
        dy0Num = dy0Num * transYRationalDenom + transYRationalNum * dy0Denom;
        dy0Denom *= transYRationalDenom;

        // Equivalent to float dx1 += transX
        dx1Num = dx1Num * transXRationalDenom + transXRationalNum * dx1Denom;
        dx1Denom *= transXRationalDenom;

        // Equivalent to float dy1 += transY
        dy1Num = dy1Num * transYRationalDenom + transYRationalNum * dy1Denom;
        dy1Denom *= transYRationalDenom;

        // Get the integral coordinates

        int l_x0 = Rational.ceil(dx0Num, dx0Denom);
        int l_y0 = Rational.ceil(dy0Num, dy0Denom);

        int l_x1 = Rational.ceil(dx1Num, dx1Denom);
        int l_y1 = Rational.ceil(dy1Num, dy1Denom);

        // Set the top left coordinate of the destination
        final Rectangle2D retValue = new Rectangle2D.Double();
        retValue.setFrame(l_x0, l_y0, l_x1 - l_x0 + 1, l_y1 - l_y0 + 1);
        return retValue;
    }

    /**
     * Builds a {@link ReferencedEnvelope} from a {@link GeographicBoundingBox}. This is useful in order to have an
     * implementation of {@link BoundingBox} from a {@link GeographicBoundingBox} which strangely does implement
     * {@link GeographicBoundingBox}.
     *
     * @param geographicBBox the {@link GeographicBoundingBox} to convert.
     * @return an instance of {@link ReferencedEnvelope}.
     */
    public static ReferencedEnvelope getReferencedEnvelopeFromGeographicBoundingBox(
            final GeographicBoundingBox geographicBBox) {
        Utilities.ensureNonNull("GeographicBoundingBox", geographicBBox);
        return new ReferencedEnvelope(
                geographicBBox.getEastBoundLongitude(),
                geographicBBox.getWestBoundLongitude(),
                geographicBBox.getSouthBoundLatitude(),
                geographicBBox.getNorthBoundLatitude(),
                DefaultGeographicCRS.WGS84);
    }

    /**
     * Builds a {@link ReferencedEnvelope} in WGS84 from a {@link GeneralBounds}.
     *
     * @param coverageEnvelope the {@link GeneralBounds} to convert.
     * @return an instance of {@link ReferencedEnvelope} in WGS84 or <code>null</code> in case a problem during the
     *     conversion occurs.
     */
    public static ReferencedEnvelope getWGS84ReferencedEnvelope(final GeneralBounds coverageEnvelope) {
        Utilities.ensureNonNull("coverageEnvelope", coverageEnvelope);
        final ReferencedEnvelope refEnv = new ReferencedEnvelope(coverageEnvelope);
        try {
            return refEnv.transform(DefaultGeographicCRS.WGS84, true);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Retrieves the dimensions of the {@link RenderedImage} at index <code>imageIndex</code> for the provided
     * {@link ImageReader} and {@link ImageInputStream}.
     *
     * <p>Notice that none of the input parameters can be <code>null</code> or a {@link NullPointerException} will be
     * thrown. Morevoer the <code>imageIndex</code> cannot be negative or an {@link IllegalArgumentException} will be
     * thrown.
     *
     * @param imageIndex the index of the image to get the dimensions for.
     * @param inStream the {@link ImageInputStream} to use as an input
     * @param reader the {@link ImageReader} to decode the image dimensions.
     * @return a {@link Rectangle} that contains the dimensions for the image at index <code>
     *     imageIndex</code>
     * @throws IOException in case the {@link ImageReader} or the {@link ImageInputStream} fail.
     */
    public static Rectangle getDimension(
            final int imageIndex, final ImageInputStream inStream, final ImageReader reader) throws IOException {
        Utilities.ensureNonNull("inStream", inStream);
        Utilities.ensureNonNull("reader", reader);
        if (imageIndex < 0)
            throw new IllegalArgumentException(MessageFormat.format(ErrorKeys.INDEX_OUT_OF_BOUNDS_$1, imageIndex));
        inStream.reset();
        reader.setInput(inStream);
        return new Rectangle(0, 0, reader.getWidth(imageIndex), reader.getHeight(imageIndex));
    }

    /**
     * Checks that the provided <code>dimensions</code> when intersected with the source region used by the provided
     * {@link ImageReadParam} instance does not result in an empty {@link Rectangle}.
     *
     * <p>Input parameters cannot be null.
     *
     * @param readParameters an instance of {@link ImageReadParam} for which we want to check the source region element.
     * @param dimensions an instance of {@link Rectangle} to use for the check.
     * @return <code>true</code> if the intersection is not empty, <code>false</code> otherwise.
     */
    public static final boolean checkEmptySourceRegion(
            final ImageReadParam readParameters, final Rectangle dimensions) {
        Utilities.ensureNonNull("readDimension", dimensions);
        Utilities.ensureNonNull("readP", readParameters);
        final Rectangle sourceRegion = readParameters.getSourceRegion();
        Rectangle.intersect(sourceRegion, dimensions, sourceRegion);
        if (sourceRegion.isEmpty()) return true;
        readParameters.setSourceRegion(sourceRegion);
        return false;
    }

    /**
     * Build a background values array using the same dataType of the input {@link SampleModel} (if available) and the
     * values provided in the input array.
     */
    public static Number[] getBackgroundValues(final SampleModel sampleModel, final double[] backgroundValues) {
        Number[] values = null;
        final int dataType = sampleModel != null ? sampleModel.getDataType() : DataBuffer.TYPE_DOUBLE;
        final int numBands = sampleModel != null ? sampleModel.getNumBands() : 1;
        switch (dataType) {
            case DataBuffer.TYPE_BYTE:
                values = new Byte[numBands];
                if (backgroundValues == null) {
                    Arrays.fill(values, Byte.valueOf((byte) 0));
                } else {
                    // we have background values available
                    for (int i = 0; i < values.length; i++)
                        values[i] = i >= backgroundValues.length
                                ? Byte.valueOf((byte) backgroundValues[0])
                                : Byte.valueOf((byte) backgroundValues[i]);
                }
                break;
            case DataBuffer.TYPE_SHORT:
            case DataBuffer.TYPE_USHORT:
                values = new Short[numBands];
                if (backgroundValues == null) Arrays.fill(values, Short.valueOf((short) 0));
                else {
                    // we have background values available
                    for (int i = 0; i < values.length; i++)
                        values[i] = i >= backgroundValues.length
                                ? Short.valueOf((short) backgroundValues[0])
                                : Short.valueOf((short) backgroundValues[i]);
                }
                break;
            case DataBuffer.TYPE_INT:
                values = new Integer[numBands];
                if (backgroundValues == null) Arrays.fill(values, Integer.valueOf(0));
                else {
                    // we have background values available
                    for (int i = 0; i < values.length; i++)
                        values[i] = i >= backgroundValues.length
                                ? Integer.valueOf((int) backgroundValues[0])
                                : Integer.valueOf((int) backgroundValues[i]);
                }
                break;
            case DataBuffer.TYPE_FLOAT:
                values = new Float[numBands];
                if (backgroundValues == null) Arrays.fill(values, Float.valueOf(0.f));
                else {
                    // we have background values available
                    for (int i = 0; i < values.length; i++)
                        values[i] = i >= backgroundValues.length
                                ? Float.valueOf((float) backgroundValues[0])
                                : Float.valueOf((float) backgroundValues[i]);
                }
                break;
            case DataBuffer.TYPE_DOUBLE:
                values = new Double[numBands];
                if (backgroundValues == null) Arrays.fill(values, Double.valueOf(0.d));
                else {
                    // we have background values available
                    for (int i = 0; i < values.length; i++)
                        values[i] = i >= backgroundValues.length
                                ? Double.valueOf(backgroundValues[0])
                                : Double.valueOf(backgroundValues[i]);
                }
                break;
        }
        return values;
    }

    /**
     * Allow to dispose this image, as well as the related image sources, readers, stream, ROI.
     *
     * @param inputImage the image to be disposed.
     */
    public static void disposeImage(RenderedImage inputImage) {
        if (inputImage != null) {
            if (inputImage instanceof PlanarImage planarImage) {

                final int nSources = planarImage.getNumSources();
                if (nSources > 0) {
                    for (int k = 0; k < nSources; k++) {
                        Object source = null;
                        try {
                            source = planarImage.getSourceObject(k);
                        } catch (ArrayIndexOutOfBoundsException e) {
                            // Ignore
                        }
                        if (source != null) {
                            if (source instanceof PlanarImage image1) {
                                disposeImage(image1);
                            } else if (source instanceof BufferedImage image) {
                                image.flush();
                                source = null;
                            }
                        }
                    }
                } else {
                    // Trying disposing the reader
                    Object imageReader = null;

                    try {
                        imageReader = inputImage.getProperty(ImageReadDescriptor.PROPERTY_NAME_IMAGE_READER);
                    } catch (NullPointerException npe) {
                        // for some reason, chained cleanup may have already cleaned (and null) some
                        // underlying images. let's ignore it
                    }

                    if (imageReader != null && imageReader instanceof ImageReader reader) {
                        @SuppressWarnings("PMD.CloseResource") // we are actually closing it
                        final ImageInputStream stream = (ImageInputStream) reader.getInput();
                        try {
                            stream.close();
                        } catch (Throwable e) {
                            // swallow this
                        }
                        try {
                            reader.dispose();
                        } catch (Throwable e) {
                            // swallow this
                        }
                    }
                }

                disposeSinglePlanarImage(planarImage);
            } else if (inputImage instanceof BufferedImage image) {
                image.flush();
                inputImage = null;
            }
        }
    }

    /** Disposes the specified image, without recursing back in the sources */
    public static void disposeSinglePlanarImage(PlanarImage planarImage) {
        // Looking for an ROI image and disposing it too. On a RenderedOp only look at an already
        // computed ROI, getProperty could compute it (and rasterize it) just to dispose it
        Object roi = null;
        try {
            roi = planarImage instanceof RenderedOp op ? op.getStoredProperty("ROI") : planarImage.getProperty("ROI");
        } catch (NullPointerException npe) {
            // for some reason, chained cleanup may have already cleaned (and null) some images
            // let's ignore it
        }
        if (roi != null && (ROI.class.equals(roi.getClass()) || roi instanceof RenderedImage)) {
            if (roi instanceof ROI roiImage) {
                Rectangle bounds = roiImage.getBounds();
                if (!bounds.isEmpty()) {
                    PlanarImage image = roiImage.getAsImage();
                    if (image != null) {
                        // do not recurse, we have ROIs that have ROIs that have ROIs ....
                        image.dispose();
                    }
                }
            } else {
                disposeImage((RenderedImage) roi);
            }
        }

        try {
            // Check extended class first
            if (planarImage instanceof WritableRenderedImageAdapter) {
                cleanField(planarImage, "theWritableImage");
                cleanField(planarImage, "theImage", true);
            } else if (planarImage instanceof RenderedImageAdapter) {
                cleanField(planarImage, "theImage");
            }
        } catch (NoSuchFieldException | IllegalAccessException e) {
            // fine, we tried
            LOGGER.log(
                    Level.FINE,
                    "Failed to clear rendered image adapters field to null. "
                            + "Not a problem per se, but if the finalizer thread is not fast enough, this might result in a OOM",
                    e);
        }
        planarImage.dispose();
    }

    /** Helper that cleans up a field */
    private static void cleanField(Object theObject, String fieldName)
            throws NoSuchFieldException, IllegalAccessException {
        cleanField(theObject, fieldName, false);
    }

    /** Helper that cleans up a field */
    private static void cleanField(Object theObject, String fieldName, boolean superClass)
            throws NoSuchFieldException, IllegalAccessException {
        // getDeclaredField only provides access to current class,
        // not superclass.
        Class<? extends Object> theClass = theObject.getClass();
        if (superClass) {
            theClass = theClass.getSuperclass();
        }
        Field f = theClass.getDeclaredField(fieldName);
        f.setAccessible(true);
        f.set(theObject, null);
    }

    /**
     * Transform a data type into a representative {@link String}.
     *
     * @return a representative {@link String}.
     */
    public static String getDatabufferTypeName(int dataType) {
        switch (dataType) {
            case DataBuffer.TYPE_USHORT:
                return "TYPE_USHORT";
            case DataBuffer.TYPE_SHORT:
                return "TYPE_SHORT";
            case DataBuffer.TYPE_INT:
                return "TYPE_INT";
            case DataBuffer.TYPE_BYTE:
                return "TYPE_BYTE";
            case DataBuffer.TYPE_FLOAT:
                return "TYPE_FLOAT";
            case DataBuffer.TYPE_DOUBLE:
                return "TYPE_DOUBLE";
            case DataBuffer.TYPE_UNDEFINED:
            default:
                throw new UnsupportedOperationException("Wrong data type:" + dataType);
        }
    }

    /**
     * Applies values rescaling if either the scales or the offsets array is non null, or has any value that is not a
     * default (1 for scales, 0 for offsets)
     *
     * @param scales The scales array
     * @param offsets The offsets array
     * @param image The image to be rescaled
     * @param hints The image processing hints, if any (can be null)
     * @return The original image, or a rescaled image
     */
    public static RenderedImage applyRescaling(Double[] scales, Double[] offsets, RenderedImage image, Hints hints) {
        // if there is nothing to do, return immediately
        if (scales == null && offsets == null) {
            return image;
        }

        // convert to primitives, apply defaults to nullable elements
        int numBands = image.getSampleModel().getNumBands();
        double[] pscales = toPrimitiveArray(scales, numBands, 1);
        double[] poffsets = toPrimitiveArray(offsets, numBands, 0);
        boolean hasRescaling = false;
        for (int i = 0; i < numBands && !hasRescaling; i++) {
            hasRescaling = poffsets[i] != 0 || pscales[i] != 1;
        }
        if (!hasRescaling) {
            return image;
        }

        // use the input hints if possible, but create a proper layout to impose the target data
        // type
        RenderingHints localHints = hints != null
                ? hints.clone()
                : (RenderingHints)
                        ImageN.getDefaultInstance().getRenderingHints().clone();
        final ImageLayout layout = Optional.ofNullable((ImageLayout) localHints.get(ImageN.KEY_IMAGE_LAYOUT))
                .map(il -> (ImageLayout) il.clone())
                .orElse(new ImageLayout2(image));
        SampleModel sm = RasterFactory.createBandedSampleModel(
                DataBuffer.TYPE_DOUBLE,
                image.getTileWidth(),
                image.getTileHeight(),
                image.getSampleModel().getNumBands());
        layout.setSampleModel(sm);
        layout.setColorModel(new ComponentColorModel(
                new NotAColorSpace(numBands), false, false, Transparency.OPAQUE, DataBuffer.TYPE_DOUBLE));
        localHints.put(ImageN.KEY_IMAGE_LAYOUT, layout);

        // at least one band is getting rescaled, apply the operation
        ImageWorker iw = new ImageWorker(image);
        iw.setRenderingHints(localHints);
        iw.rescale(pscales, poffsets);
        return iw.getRenderedImage();
    }

    private static double[] toPrimitiveArray(Double[] input, int numBands, double defaultValue) {
        double[] result = new double[numBands];
        Arrays.fill(result, defaultValue);

        if (input != null) {
            int loopMax = Math.min(input.length, numBands);
            for (int i = 0; i < loopMax; i++) {
                Double v = input[i];
                if (v != null) {
                    result[i] = v;
                }
            }
        }

        return result;
    }

    /**
     * Computes and applies suitable subsampling factors on the given {@link ImageReadParam}.
     *
     * <p>The method determines integer subsampling factors based on the ratio between the requested resolution and the
     * selected overview resolution, and applies several adjustments to ensure both quality and seamless rendering:
     *
     * <ul>
     *   <li>Uses {@code floor(ratio + epsilon)} to derive the base subsampling factor, avoiding oversampling and
     *       rounding errors.
     *   <li>Optionally increases the factor by +1 if this provides a closer match to the requested resolution and the
     *       relative error remains within a configurable tolerance (default 3%). This reduces the number of pixels
     *       read, improving performance with negligible quality loss.
     *   <li>Clamps the factors so they are never less than 1 or greater than the raster width/height.
     *   <li>If a source region is defined, aligns its x/y/width/height to multiples of the subsampling factors. This
     *       prevents “whiteline” artifacts (seams) by ensuring no partial rows/columns are skipped during read.
     *       Negative x/y are not expected at this stage (they would be rejected by {@code ImageReadParam}), but
     *       clipping to ≥0 is performed defensively.
     * </ul>
     *
     * @param readParameters the read parameters on which to set the source region and subsampling
     * @param requestedRes the resolution requested by the client (x,y)
     * @param selectedRes the resolution of the selected overview (x,y)
     * @param rasterWidth full width of the raster
     * @param rasterHeight full height of the raster
     */
    public static void setSubsamplingFactors(
            ImageReadParam readParameters,
            double[] requestedRes,
            double[] selectedRes,
            int rasterWidth,
            int rasterHeight) {
        // DECIMATION ON READING
        // Setting subsampling factors with some checks
        // 1) the subsampling factors cannot be zero
        // 2) the subsampling factors cannot be such that the w or h are zero
        // Note: using "round" instead of floor to go for the closest subsampling factory
        // improves quality
        // /////////////////////////////////////////////////////////////////////

        // Control parameters
        // Small epsilon to avoid floating point errors when using floor
        final double resEpsilon = Double.parseDouble(System.getProperty("IMAGEUTILITIES.RES_EPSILON", "1e-9"));
        // Relative tolerance (3%) that allows a slight upward adjustment
        // of the subsampling factor when the difference is minimal,
        // improving alignment without losing noticeable quality.
        final double overviewTolerance =
                Double.parseDouble(System.getProperty("IMAGEUTILITIES.OVERVIEW_TOLERANCE", "0.03"));

        // Ratios between requested resolution and the resolution of the selected overview
        final double ratioX = requestedRes[0] / selectedRes[0];
        final double ratioY = requestedRes[1] / selectedRes[1];

        // Use floor to avoid overshooting the factor.
        // Adding epsilon prevents wrong rounding due to floating-point noise.
        int subSamplingFactorX = (int) Math.floor(ratioX + resEpsilon);
        int subSamplingFactorY = (int) Math.floor(ratioY + resEpsilon);

        // Ensure subsampling factors are never less than 1
        // (0 is invalid, we always need at least one pixel step).
        subSamplingFactorX = Math.max(1, subSamplingFactorX);
        subSamplingFactorY = Math.max(1, subSamplingFactorY);

        // Explicit clamp per dimension (replaces integer division)
        // Ensures we never request a factor larger than the raster size
        if (subSamplingFactorX > rasterWidth) subSamplingFactorX = rasterWidth;
        if (subSamplingFactorY > rasterHeight) subSamplingFactorY = rasterHeight;

        // Check if increasing the factor by +1 yields a closer match
        // to the requested ratio, but only if the relative error
        // stays within the tolerance (3% in this case).
        int candidateX = subSamplingFactorX + 1;
        if (candidateX <= rasterWidth) {
            double relErrFloor = Math.abs(ratioX - subSamplingFactorX) / Math.max(ratioX, 1e-9);
            double relErrUp = Math.abs(ratioX - candidateX) / Math.max(ratioX, 1e-9);
            if (relErrUp <= overviewTolerance && relErrUp < relErrFloor) {
                subSamplingFactorX = candidateX;
            }
        }
        int candidateY = subSamplingFactorY + 1;
        if (candidateY <= rasterHeight) {
            double relErrFloor = Math.abs(ratioY - subSamplingFactorY) / Math.max(ratioY, 1e-9);
            double relErrUp = Math.abs(ratioY - candidateY) / Math.max(ratioY, 1e-9);
            if (relErrUp <= overviewTolerance && relErrUp < relErrFloor) {
                subSamplingFactorY = candidateY;
            }
        }

        // Align SourceRegion to subsampling factors to avoid seams
        // If there is a source region, adjust it so (x,y,width,height) are multiples of the factors
        java.awt.Rectangle region = readParameters.getSourceRegion();
        if (region != null) {
            // Align x and y to the lower multiple of the factors
            int alignedX = region.x - Math.floorMod(region.x, subSamplingFactorX);
            int alignedY = region.y - Math.floorMod(region.y, subSamplingFactorY);

            // Align width/height to the lower multiple of the factors (avoids half rows/columns)
            int alignedW = region.width - Math.floorMod(region.width, subSamplingFactorX);
            int alignedH = region.height - Math.floorMod(region.height, subSamplingFactorY);

            // Ensure positive, non-zero sizes (at least one subsampling block)
            if (alignedW <= 0) alignedW = subSamplingFactorX;
            if (alignedH <= 0) alignedH = subSamplingFactorY;

            // Conservative clipping if realignment exceeds raster bounds
            // (assuming (0,0)-(rasterWidth,rasterHeight) as the full raster bounds)
            if (alignedX < 0) alignedX = 0;
            if (alignedY < 0) alignedY = 0;
            if (alignedX + alignedW > rasterWidth) alignedW = Math.max(subSamplingFactorX, rasterWidth - alignedX);
            if (alignedY + alignedH > rasterHeight) alignedH = Math.max(subSamplingFactorY, rasterHeight - alignedY);

            readParameters.setSourceRegion(new java.awt.Rectangle(alignedX, alignedY, alignedW, alignedH));
        }

        // Finally, apply the sanitized and aligned subsampling
        readParameters.setSourceSubsampling(subSamplingFactorX, subSamplingFactorY, 0, 0);
    }
}
