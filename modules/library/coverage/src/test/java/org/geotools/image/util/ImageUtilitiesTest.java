/*
 *    GeoTools - The Open Source Java GIS Toolkit
 *    http://geotools.org
 *
 *    (C) 2018, Open Source Geospatial Foundation (OSGeo)
 *
 *    This library is free software; you can redistribute it and/or
 *    modify it under the terms of the GNU Lesser General Public
 *    License as published by the Free Software Foundation;
 *    version 2.1 of the License.
 *
 *    This library is distributed in the hope that it will be useful,
 *    but WITHOUT ANY WARRANTY; without even the implied warranty of
 *    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 *
 *
 */
package org.geotools.image.util;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import java.awt.Image;
import java.awt.Rectangle;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.image.BufferedImage;
import java.awt.image.ComponentColorModel;
import java.awt.image.DataBuffer;
import java.awt.image.MultiPixelPackedSampleModel;
import java.awt.image.RenderedImage;
import java.awt.image.SampleModel;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageTypeSpecifier;
import javax.imageio.metadata.IIOMetadata;
import javax.imageio.stream.MemoryCacheImageInputStream;
import org.eclipse.imagen.ImageLayout;
import org.eclipse.imagen.ImageN;
import org.eclipse.imagen.Interpolation;
import org.eclipse.imagen.ParameterBlockImageN;
import org.eclipse.imagen.PlanarImage;
import org.eclipse.imagen.ROI;
import org.eclipse.imagen.ROIShape;
import org.eclipse.imagen.RenderedOp;
import org.eclipse.imagen.TiledImage;
import org.eclipse.imagen.WarpAffine;
import org.eclipse.imagen.WritableRenderedImageAdapter;
import org.eclipse.imagen.media.imageread.ImageReadDescriptor;
import org.geotools.image.GTWarpPropertyGenerator;
import org.geotools.util.factory.Hints;
import org.hamcrest.CoreMatchers;
import org.junit.Test;

public class ImageUtilitiesTest {

    @Test
    public void testDisposeReader() {
        // build a stream and a reader on top of a one pixel GIF image,
        // with a check on whether they get disposed of
        AtomicBoolean readerDisposed = new AtomicBoolean(false);
        AtomicBoolean streamDisposed = new AtomicBoolean(false);
        byte[] bytes = Base64.getDecoder().decode("R0lGODlhAQABAAAAACH5BAEKAAEALAAAAAABAAEAAAICTAEAOw==");
        MemoryCacheImageInputStream is = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes)) {
            @Override
            public void close() {
                streamDisposed.set(true);
            }
        };
        final ImageReader nativeReader =
                ImageIO.getImageReadersByFormatName("GIF").next();
        nativeReader.setInput(is);
        ImageReader reader = new ImageReader(null) {

            @Override
            public int getNumImages(boolean allowSearch) throws IOException {
                return nativeReader.getNumImages(allowSearch);
            }

            @Override
            public int getWidth(int imageIndex) throws IOException {
                return nativeReader.getWidth(imageIndex);
            }

            @Override
            public int getHeight(int imageIndex) throws IOException {
                return nativeReader.getHeight(imageIndex);
            }

            @Override
            public Iterator<ImageTypeSpecifier> getImageTypes(int imageIndex) throws IOException {
                return nativeReader.getImageTypes(imageIndex);
            }

            @Override
            public IIOMetadata getStreamMetadata() throws IOException {
                return nativeReader.getStreamMetadata();
            }

            @Override
            public IIOMetadata getImageMetadata(int imageIndex) throws IOException {
                return nativeReader.getImageMetadata(imageIndex);
            }

            @Override
            public BufferedImage read(int imageIndex, ImageReadParam param) throws IOException {
                return nativeReader.read(imageIndex, param);
            }

            @Override
            public void dispose() {
                nativeReader.dispose();
                readerDisposed.set(true);
            }
        };
        // wrap it in a image read
        RenderedOp image = ImageReadDescriptor.create(is, 0, false, false, false, null, null, null, reader, null);

        // dispose the chain, check the stream and reader have been disposed of
        ImageUtilities.disposePlanarImageChain(image);
        assertTrue(streamDisposed.get());
        assertTrue(readerDisposed.get());
    }

    @Test
    public void testDisposeWritableRenderedImage()
            throws NoSuchFieldException, SecurityException, IllegalArgumentException, IllegalAccessException {
        BufferedImage bi = new BufferedImage(256, 256, BufferedImage.TYPE_BYTE_GRAY);
        WritableRenderedImageAdapter wria = new WritableRenderedImageAdapter(bi);
        ImageUtilities.disposeSinglePlanarImage(wria);
        // Without the fix, both fields would have been NOT null
        Class<? extends Object> theClass = wria.getClass();
        Field f = theClass.getSuperclass().getDeclaredField("theImage");
        f.setAccessible(true);
        Object image = f.get(wria);
        assertNull(image);
        f = theClass.getDeclaredField("theWritableImage");
        f.setAccessible(true);
        image = f.get(wria);
        assertNull(image);
    }

    @Test
    public void testPixelRescaleNoArrays() throws Exception {
        BufferedImage bi = new BufferedImage(100, 100, BufferedImage.TYPE_BYTE_GRAY);
        bi.getData().getDataBuffer().setElemDouble(0, 0, 10);
        assertSame(bi, ImageUtilities.applyRescaling(null, null, bi, null));
    }

    @Test
    public void testPixelRescaleFull() throws Exception {
        BufferedImage bi = new BufferedImage(100, 100, BufferedImage.TYPE_BYTE_GRAY);
        bi.getRaster().getDataBuffer().setElemDouble(0, 0, 10);
        RenderedImage result = ImageUtilities.applyRescaling(new Double[] {10d}, new Double[] {1d}, bi, null);
        assertEquals(DataBuffer.TYPE_DOUBLE, result.getSampleModel().getDataType());
        assertThat(result.getColorModel(), CoreMatchers.instanceOf(ComponentColorModel.class));
        double[] pixel = new double[1];
        result.getData().getPixel(0, 0, pixel);
        assertEquals(101, pixel[0], 0d);
    }

    @Test
    public void testPixelRescaleCustomHints() throws Exception {
        BufferedImage bi = new BufferedImage(100, 100, BufferedImage.TYPE_BYTE_GRAY);
        bi.getRaster().getDataBuffer().setElemDouble(0, 0, 10);
        ImageLayout layout = new ImageLayout(bi);
        layout.setTileHeight(50);
        layout.setTileWidth(50);
        RenderedImage result = ImageUtilities.applyRescaling(
                new Double[] {10d}, new Double[] {1d}, bi, new Hints(ImageN.KEY_IMAGE_LAYOUT, layout));
        assertEquals(DataBuffer.TYPE_DOUBLE, result.getSampleModel().getDataType());
        assertEquals(50, result.getTileWidth());
        assertEquals(50, result.getTileHeight());
        assertThat(result.getColorModel(), CoreMatchers.instanceOf(ComponentColorModel.class));
        double[] pixel = new double[1];
        result.getData().getPixel(0, 0, pixel);
        assertEquals(101, pixel[0], 0d);
    }

    @Test
    public void testPixelRescaleOnlyScales() throws Exception {
        BufferedImage bi = new BufferedImage(100, 100, BufferedImage.TYPE_BYTE_GRAY);
        bi.getRaster().getDataBuffer().setElemDouble(0, 0, 10);
        RenderedImage result = ImageUtilities.applyRescaling(new Double[] {10d}, null, bi, null);
        assertEquals(DataBuffer.TYPE_DOUBLE, result.getSampleModel().getDataType());
        assertThat(result.getColorModel(), CoreMatchers.instanceOf(ComponentColorModel.class));
        double[] pixel = new double[1];
        result.getData().getPixel(0, 0, pixel);
        assertEquals(100, pixel[0], 0d);
    }

    @Test
    public void testPixelRescaleOnlyOffset() throws Exception {
        BufferedImage bi = new BufferedImage(100, 100, BufferedImage.TYPE_BYTE_GRAY);
        bi.getRaster().getDataBuffer().setElemDouble(0, 0, 10);
        RenderedImage result = ImageUtilities.applyRescaling(null, new Double[] {10d}, bi, null);
        assertEquals(DataBuffer.TYPE_DOUBLE, result.getSampleModel().getDataType());
        assertThat(result.getColorModel(), CoreMatchers.instanceOf(ComponentColorModel.class));
        double[] pixel = new double[1];
        result.getData().getPixel(0, 0, pixel);
        assertEquals(20, pixel[0], 0d);
    }

    /** A footprint {@link ROIShape} that counts how many times it gets used */
    private static class CountingROIShape extends ROIShape {
        private static final long serialVersionUID = 1L;
        final AtomicInteger accesses = new AtomicInteger();

        CountingROIShape(Shape shape) {
            super(shape);
        }

        @Override
        public Rectangle getBounds() {
            accesses.incrementAndGet();
            return super.getBounds();
        }

        @Override
        public Shape getAsShape() {
            accesses.incrementAndGet();
            return super.getAsShape();
        }

        @Override
        public PlanarImage getAsImage() {
            accesses.incrementAndGet();
            return super.getAsImage();
        }
    }

    /**
     * Builds footprint, warp, crop, the shape of a reprojected mosaic chain. The warp ROI is a raster ROI larger than
     * the crop, so reading the crop ROI makes ImageN rasterize the crop bounds to clip it.
     */
    private RenderedOp buildRoiChain(ROIShape footprint) {
        GTWarpPropertyGenerator.register(false);
        TiledImage source = new TiledImage(new BufferedImage(1024, 1024, BufferedImage.TYPE_BYTE_GRAY), 256, 256);
        source.setProperty("ROI", footprint);
        ParameterBlockImageN wpb = new ParameterBlockImageN("Warp");
        wpb.setSource(source, 0);
        wpb.setParameter("warp", new WarpAffine(AffineTransform.getTranslateInstance(-1, -1)));
        wpb.setParameter("interpolation", Interpolation.getInstance(Interpolation.INTERP_NEAREST));
        RenderedOp warped = ImageN.create("Warp", wpb);
        ParameterBlockImageN cpb = new ParameterBlockImageN("Crop");
        cpb.setSource(warped, 0);
        cpb.setParameter("x", 100f).setParameter("y", 100f);
        cpb.setParameter("width", 800f).setParameter("height", 800f);
        RenderedOp crop = ImageN.create("Crop", cpb);
        // rendered, as it happens when the response is written
        crop.getTile(crop.getMinTileX(), crop.getMinTileY());
        return crop;
    }

    @Test
    public void testDisposeDoesNotComputeROI() {
        CountingROIShape footprint = new CountingROIShape(new Ellipse2D.Double(32, 32, 960, 960));
        RenderedOp crop = buildRoiChain(footprint);
        assertEquals("rendering does not use the footprint", 0, footprint.accesses.get());

        // nobody asked for the ROI, disposing the chain should not compute it (nor rasterize it to clip it)
        ImageUtilities.disposePlanarImageChain(crop);
        assertEquals("dispose computed the ROI", 0, footprint.accesses.get());
    }

    @Test
    public void testDisposeComputedROIClipReleased() {
        RenderedOp crop = buildRoiChain(new ROIShape(new Ellipse2D.Double(32, 32, 960, 960)));
        ROI roi = (ROI) crop.getProperty("ROI");
        assertEquals(new Rectangle(100, 100, 800, 800), roi.getBounds());
        // dispose reads the clip the caller got
        assertSame(roi, crop.getStoredProperty("ROI"));
        // the clip is an "and" of the warp ROI image and the crop bounds
        RenderedOp clip = (RenderedOp) roi.getAsImage();
        PlanarImage warpROI = clip.getSourceImage(0);
        assertEquals(List.of(clip), warpROI.getSinks());

        ImageUtilities.disposePlanarImageChain(crop);

        // a disposed image leaves the sinks of its sources
        assertNull(warpROI.getSinks());
    }

    /** An image tracking its disposal. The bilevel one can back a ROI, which uses it as is */
    @SuppressWarnings("unchecked") // PlanarImage.getSources() returns a raw Vector
    private static class DisposeTrackingImage extends TiledImage {
        boolean disposed;

        DisposeTrackingImage(int width, int height) {
            this(new MultiPixelPackedSampleModel(DataBuffer.TYPE_BYTE, width, height, 1));
        }

        DisposeTrackingImage(SampleModel sampleModel) {
            super(0, 0, sampleModel.getWidth(), sampleModel.getHeight(), 0, 0, sampleModel, null);
        }

        static DisposeTrackingImage gray(int size) {
            return new DisposeTrackingImage(
                    new BufferedImage(size, size, BufferedImage.TYPE_BYTE_GRAY).getSampleModel());
        }

        @Override
        public synchronized void dispose() {
            disposed = true;
            super.dispose();
        }
    }

    private static RenderedOp crop(RenderedImage source, int x, int y, int width, int height) {
        ParameterBlockImageN pb = new ParameterBlockImageN("Crop");
        pb.setSource(source, 0);
        pb.setParameter("x", (float) x).setParameter("y", (float) y);
        pb.setParameter("width", (float) width).setParameter("height", (float) height);
        return ImageN.create("Crop", pb);
    }

    @Test
    public void testDisposeComputedROIReleased() {
        DisposeTrackingImage roiImage = new DisposeTrackingImage(256, 256);
        ROI roi = new ROI(roiImage);
        assertSame(roiImage, roi.getAsImage());
        TiledImage source = new TiledImage(new BufferedImage(256, 256, BufferedImage.TYPE_BYTE_GRAY), 128, 128);
        source.setProperty("ROI", roi);
        RenderedOp crop = crop(source, 0, 0, 256, 256);
        // the ROI is computed on the crop, copied from the source
        assertSame(roi, crop.getProperty("ROI"));

        ImageUtilities.disposeSinglePlanarImage(crop);
        assertTrue(roiImage.disposed);
    }

    @Test
    public void testDisposeROIOfPlanarImage() {
        // not a RenderedOp, the ROI is just read and disposed as before
        DisposeTrackingImage roiImage = new DisposeTrackingImage(256, 256);
        TiledImage source = new TiledImage(new BufferedImage(256, 256, BufferedImage.TYPE_BYTE_GRAY), 128, 128);
        source.setProperty("ROI", new ROI(roiImage));

        ImageUtilities.disposeSinglePlanarImage(source);
        assertTrue(roiImage.disposed);
    }

    private static RenderedOp add(RenderedImage source0, RenderedImage source1) {
        ParameterBlockImageN pb = new ParameterBlockImageN("Add");
        pb.setSource(source0, 0);
        pb.setSource(source1, 1);
        RenderedOp op = ImageN.create("Add", pb);
        op.getTile(0, 0);
        return op;
    }

    @Test
    public void testDisposeChainDoesNotReachChainsSharingASource() {
        // two chains sharing a source, as two requests sharing a cached footprint ROI image
        DisposeTrackingImage shared = DisposeTrackingImage.gray(64);
        DisposeTrackingImage own1 = DisposeTrackingImage.gray(64);
        DisposeTrackingImage own2 = DisposeTrackingImage.gray(64);
        RenderedOp chain1 = add(shared, own1);
        CountingOp chain2 = countingAdd(shared, own2);

        ImageUtilities.disposePlanarImageChain(chain1);
        assertTrue(own1.disposed);
        assertTrue(shared.disposed);
        // the other chain is still in use, going up to the shared source must not dispose it
        assertFalse(own2.disposed);
        assertEquals(0, chain2.disposals.get());
    }

    @Test
    public void testDisposeChainFromTheMiddle() {
        DisposeTrackingImage source = DisposeTrackingImage.gray(64);
        DisposeTrackingImage other = DisposeTrackingImage.gray(64);
        DisposeTrackingImage downstreamSource = DisposeTrackingImage.gray(64);
        RenderedOp middle = add(source, other);
        // kept in a local, sinks are weakly referenced and could be garbage collected
        CountingOp downstream = countingAdd(middle, downstreamSource);

        // downstream sinks and their sources are still reached
        ImageUtilities.disposePlanarImageChain(middle);
        assertTrue(source.disposed);
        assertTrue(other.disposed);
        assertTrue(downstreamSource.disposed);
        assertEquals(1, downstream.disposals.get());
    }

    @Test
    public void testDisposeChainWithoutROI() {
        TiledImage source = new TiledImage(new BufferedImage(256, 256, BufferedImage.TYPE_BYTE_GRAY), 128, 128);
        RenderedOp crop = crop(source, 10, 10, 200, 200);
        crop.getTile(crop.getMinTileX(), crop.getMinTileY());

        ImageUtilities.disposePlanarImageChain(crop);
        assertEquals(Image.UndefinedProperty, crop.getStoredProperty("ROI"));
        assertEquals(Image.UndefinedProperty, source.getProperty("ROI"));
    }

    /** A RenderedOp counting how many times it gets disposed */
    @SuppressWarnings("unchecked") // RenderedOp.getSources returns a raw Vector
    private static class CountingOp extends RenderedOp {
        final AtomicInteger disposals = new AtomicInteger();

        CountingOp(ParameterBlockImageN pb) {
            super(pb.getOperationDescriptor().getName(), pb, null);
        }

        @Override
        public synchronized void dispose() {
            disposals.incrementAndGet();
            super.dispose();
        }
    }

    /**
     * A linear chain of Format operations on a small source, each rendered as it is added. The type alternates, a
     * Format to the same type would be collapsed onto its source.
     */
    private static List<CountingOp> formatChain(RenderedImage source, int length) {
        List<CountingOp> chain = new ArrayList<>(length);
        RenderedImage previous = source;
        for (int i = 0; i < length; i++) {
            ParameterBlockImageN pb = new ParameterBlockImageN("Format");
            pb.setSource(previous, 0);
            pb.setParameter("dataType", i % 2 == 0 ? DataBuffer.TYPE_USHORT : DataBuffer.TYPE_BYTE);
            CountingOp op = new CountingOp(pb);
            op.getRendering();
            chain.add(op);
            previous = op;
        }
        return chain;
    }

    private static CountingOp countingAdd(RenderedImage source0, RenderedImage source1) {
        ParameterBlockImageN pb = new ParameterBlockImageN("Add");
        pb.setSource(source0, 0);
        pb.setSource(source1, 1);
        CountingOp op = new CountingOp(pb);
        op.getRendering();
        return op;
    }

    private static void assertDisposedOnce(List<CountingOp> ops) {
        for (int i = 0; i < ops.size(); i++) {
            assertEquals("disposals of image " + i, 1, ops.get(i).disposals.get());
        }
    }

    @Test
    public void testDisposeChainFromTip() {
        DisposeTrackingImage source = DisposeTrackingImage.gray(8);
        List<CountingOp> chain = formatChain(source, 20000);

        ImageUtilities.disposePlanarImageChain(chain.get(chain.size() - 1));

        assertDisposedOnce(chain);
        assertTrue(source.disposed);
    }

    @Test
    public void testDisposeChainFromHead() {
        DisposeTrackingImage source = DisposeTrackingImage.gray(8);
        List<CountingOp> chain = formatChain(source, 20000);

        ImageUtilities.disposePlanarImageChain(chain.get(0));

        assertDisposedOnce(chain);
        assertTrue(source.disposed);
    }

    @Test
    public void testDisposeChainFromTheMiddleDisposesOnce() {
        DisposeTrackingImage source = DisposeTrackingImage.gray(8);
        List<CountingOp> chain = formatChain(source, 100);

        ImageUtilities.disposePlanarImageChain(chain.get(50));

        // the whole chain is reached, downstream and upstream, each image once
        assertDisposedOnce(chain);
        assertTrue(source.disposed);
    }

    @Test
    public void testDisposeBranchedGraph() {
        // source -> a, source -> b, (a, b) -> c, plus another chain sharing the source
        DisposeTrackingImage source = DisposeTrackingImage.gray(8);
        CountingOp a = formatChain(source, 1).get(0);
        CountingOp b = formatChain(source, 1).get(0);
        CountingOp c = countingAdd(a, b);
        DisposeTrackingImage own = DisposeTrackingImage.gray(8);
        CountingOp other = countingAdd(source, own);

        ImageUtilities.disposePlanarImageChain(a);

        // downstream of a: c, and the sources of c: b, then source
        assertDisposedOnce(Arrays.asList(a, b, c));
        assertTrue(source.disposed);
        // the other chain sharing the source is not downstream of a
        assertEquals(0, other.disposals.get());
        assertFalse(own.disposed);
    }

    @Test
    public void testDisposeDiamondFromSource() {
        DisposeTrackingImage source = DisposeTrackingImage.gray(8);
        List<CountingOp> left = formatChain(source, 3);
        List<CountingOp> right = formatChain(source, 5);
        CountingOp merge = countingAdd(left.get(2), right.get(4));
        CountingOp tail = formatChain(merge, 2).get(1);

        ImageUtilities.disposePlanarImageChain(source);

        assertTrue(source.disposed);
        assertDisposedOnce(left);
        assertDisposedOnce(right);
        assertEquals(1, merge.disposals.get());
        assertEquals(1, tail.disposals.get());
    }
}
