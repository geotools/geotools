/*
 *    GeoTools - The Open Source Java GIS Toolkit
 *    http://geotools.org
 *
 *    (C) 2026, Open Source Geospatial Foundation (OSGeo)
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
package org.geotools.renderer.lite.gridcoverage2d;

import static org.geotools.coverage.grid.io.ReadPaddingCalculator.DEFAULT_PADDING;
import static org.geotools.renderer.lite.gridcoverage2d.GridCoverageReaderHelper.toGridRange;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.lessThanOrEqualTo;
import static org.junit.Assert.assertEquals;

import java.awt.Rectangle;
import java.util.List;
import org.eclipse.imagen.Interpolation;
import org.geotools.api.geometry.BoundingBox;
import org.geotools.api.parameter.GeneralParameterValue;
import org.geotools.api.parameter.ParameterValue;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.api.referencing.operation.MathTransform;
import org.geotools.coverage.grid.GridEnvelope2D;
import org.geotools.coverage.grid.GridGeometry2D;
import org.geotools.gce.imagemosaic.ImageMosaicFormat;
import org.geotools.geometry.jts.ReferencedEnvelope;
import org.geotools.referencing.CRS;
import org.geotools.referencing.crs.DefaultGeographicCRS;
import org.geotools.referencing.operation.projection.MapProjection;
import org.geotools.renderer.crs.ProjectionHandler;
import org.geotools.renderer.crs.ProjectionHandlerFinder;
import org.geotools.renderer.crs.WrappingProjectionHandler;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.Polygon;

/**
 * Checks the read grid chosen by {@link GridCoverageReaderHelper} when a large, high resolution raster covers a small
 * part of the requested map, with advanced projection handling:
 *
 * <ul>
 *   <li>the read resolution is close to the size of one output pixel over the raster, not the one computed over the
 *       whole area the projection handler allows;
 *   <li>the read grid size and its gutter stay in the int range;
 *   <li>the area used for the resolution is the part of the projection handler cut where the raster has data.
 * </ul>
 */
public class GridCoverageReaderHelperReadResolutionTest {

    /** Area covered by the layer, near the 9 E meridian */
    private static final ReferencedEnvelope FOOTPRINT =
            new ReferencedEnvelope(8.12, 9.84, 38.86, 41.31, DefaultGeographicCRS.WGS84);

    /** Native pixel size of the layer, in meters */
    private static final double PIXEL_SIZE = 0.9525;

    private boolean skipSanityChecks;

    @Before
    public void setup() {
        // as in production, where assertions are disabled
        skipSanityChecks = MapProjection.SKIP_SANITY_CHECKS;
        MapProjection.SKIP_SANITY_CHECKS = true;
    }

    @After
    public void cleanup() {
        MapProjection.SKIP_SANITY_CHECKS = skipSanityChecks;
    }

    /** GetMap 256x256 in CRS:84 on half of the world. The layer covers about 3 x 7 output pixels */
    @Test
    public void testHalfWorldOnTransverseMercator() throws Exception {
        StubLayerReader reader = footprintLayer("EPSG:3003");
        ReferencedEnvelope mapExtent = new ReferencedEnvelope(0, 180, 0, 85.0511287798066, CRS.decode("CRS:84"));

        assertCloseToOutputPixel(reader, mapExtent, 256);
    }

    /** Europe in EPSG:4326 (latitude first) on a transverse Mercator layer with a far central meridian */
    @Test
    public void testEuropeLatLonOnTransverseMercator() throws Exception {
        StubLayerReader reader = footprintLayer("EPSG:3004");
        ReferencedEnvelope mapExtent = new ReferencedEnvelope(34, 72, -25, 45, CRS.decode("EPSG:4326"));

        assertCloseToOutputPixel(reader, mapExtent, 256);
    }

    /** Europe in web mercator on a UTM layer */
    @Test
    public void testEuropeWebMercatorOnUTM() throws Exception {
        StubLayerReader reader = footprintLayer("EPSG:32632");
        CoordinateReferenceSystem webMercator = CRS.decode("EPSG:3857");
        ReferencedEnvelope mapExtent =
                new ReferencedEnvelope(-25, 45, 34, 72, DefaultGeographicCRS.WGS84).transform(webMercator, true);

        assertCloseToOutputPixel(reader, mapExtent, 1024);
    }

    /** The map shows only the layer: the read resolution stays close to the output pixel size */
    @Test
    public void testLayerExtent() throws Exception {
        StubLayerReader reader = footprintLayer("EPSG:3003");
        ReferencedEnvelope mapExtent = new ReferencedEnvelope(FOOTPRINT, CRS.decode("CRS:84"));

        assertCloseToOutputPixel(reader, mapExtent, 256);
    }

    /**
     * World map in CRS:84, 1024 px, on a UTM layer, classic (not accurate) resolution computation. A resolution
     * computed over the whole valid area of the projection would give a read grid beyond the int range on one axis.
     */
    @Test
    public void testWorldClassicOnUTM() throws Exception {
        StubLayerReader reader = footprintLayer("EPSG:32632");
        ReferencedEnvelope mapExtent = new ReferencedEnvelope(-180, 180, -90, 90, CRS.decode("CRS:84"));

        assertCloseToOutputPixel(reader, mapExtent, 1024, classicResolution());
        // every read, also those that miss the layer
        for (GridGeometry2D read : reader.requests) {
            assertThat("read grid " + read.getGridRange2D(), read.getGridRange2D().width, greaterThan(0));
            assertThat("read grid " + read.getGridRange2D(), read.getGridRange2D().height, greaterThan(0));
        }
    }

    /**
     * The map edge overlaps the layer by about 1/40 of an output pixel, classic (not accurate) resolution computation
     */
    @Test
    public void testThinOverlapClassic() throws Exception {
        StubLayerReader reader = geographicLayer(FOOTPRINT);
        // a 20 degrees map on 256 pixels, padded by the helper on each side: put its east edge one padding west of
        // the layer, plus 0.002 degrees, so that the padded map overlaps the layer by 0.002 degrees
        double outputPixel = 20.0 / 256;
        double east = FOOTPRINT.getMinX() - DEFAULT_PADDING * outputPixel + 0.002;
        // EPSG:4326 has latitude first
        ReferencedEnvelope mapExtent = new ReferencedEnvelope(30, 50, east - 20, east, CRS.decode("EPSG:4326"));

        assertCloseToOutputPixel(reader, mapExtent, 256, classicResolution());
    }

    /** A read grid 20 pixels larger than {@link Integer#MAX_VALUE} on one axis is clamped to it */
    @Test
    public void testReadGridRangeOverflow() {
        ReferencedEnvelope envelope = new ReferencedEnvelope(0, 1000, 0, 1000, null);
        double resolution = envelope.getWidth() / (Integer.MAX_VALUE + 20L);

        assertEquals(gridRange(Integer.MAX_VALUE, 1000), toGridRange(envelope, new double[] {resolution, 1}));
    }

    /** A zero resolution gives an infinite size, clamped to {@link Integer#MAX_VALUE} */
    @Test
    public void testReadGridRangeZeroResolution() {
        ReferencedEnvelope envelope = new ReferencedEnvelope(0, 1000, 0, 1000, null);

        assertEquals(gridRange(Integer.MAX_VALUE, 1000), toGridRange(envelope, new double[] {0, 1}));
    }

    /** Sizes round to the nearest pixel: 10 / 4 = 2.5 becomes 3, 10 / 6 = 1.67 becomes 2 */
    @Test
    public void testReadGridRangeRounding() {
        ReferencedEnvelope envelope = new ReferencedEnvelope(0, 10, 0, 10, null);

        assertEquals(gridRange(3, 2), toGridRange(envelope, new double[] {4, 6}));
    }

    /** A negative resolution, as for a flipped axis, gives the same size as a positive one */
    @Test
    public void testReadGridRangeNegativeResolution() {
        ReferencedEnvelope envelope = new ReferencedEnvelope(0, 10, 0, 10, null);

        assertEquals(gridRange(3, 2), toGridRange(envelope, new double[] {-4, -6}));
    }

    /** The read grid is at least one pixel: 1 / 1000 rounds to 0 on x, 0 / 0 is NaN on y */
    @Test
    public void testReadGridRangeMinimum() {
        ReferencedEnvelope envelope = new ReferencedEnvelope(0, 1, 0, 0, null);

        assertEquals(gridRange(1, 1), toGridRange(envelope, new double[] {1000, 0}));
    }

    /** The gutter around a read grid of {@link Integer#MAX_VALUE} pixels keeps that size instead of wrapping around */
    @Test
    public void testReadGutterOverflow() throws Exception {
        GridCoverageReaderHelper helper = new GridCoverageReaderHelper(
                geographicLayer(new ReferencedEnvelope(0, 10, -5, 5, DefaultGeographicCRS.WGS84)),
                new Rectangle(256, 256),
                new ReferencedEnvelope(-180, 180, -90, 90, DefaultGeographicCRS.WGS84),
                Interpolation.getInstance(Interpolation.INTERP_NEAREST),
                null);
        ReferencedEnvelope envelope = new ReferencedEnvelope(0, 1000, 0, 1000, null);

        GridGeometry2D padded =
                helper.applyReadGutter(new GridGeometry2D(gridRange(Integer.MAX_VALUE, 1000), envelope));

        GridEnvelope2D expected =
                new GridEnvelope2D(-DEFAULT_PADDING, -DEFAULT_PADDING, Integer.MAX_VALUE, 1000 + 2 * DEFAULT_PADDING);
        assertEquals(expected, padded.getGridRange2D());
    }

    /** The layer does not overlap the envelope: the larger part of the dateline split is kept */
    @Test
    public void testReduceEnvelopeKeepsLargestPart() throws Exception {
        StubLayerReader reader = geographicLayer(new ReferencedEnvelope(0, 10, -5, 5, DefaultGeographicCRS.WGS84));

        ReferencedEnvelope reduced = reduceAcrossDateline(reader);

        assertEquals(new ReferencedEnvelope(-180, -150, -10, 10, DefaultGeographicCRS.WGS84), reduced);
    }

    /** The layer sits on the smaller part of the dateline split: that part is kept, cut to the layer */
    @Test
    public void testReduceEnvelopeKeepsPartWithData() throws Exception {
        StubLayerReader reader = geographicLayer(new ReferencedEnvelope(172, 178, -5, 5, DefaultGeographicCRS.WGS84));

        ReferencedEnvelope reduced = reduceAcrossDateline(reader);

        assertEquals(new ReferencedEnvelope(172, 178, -5, 5, DefaultGeographicCRS.WGS84), reduced);
    }

    /** The layer covering {@link #FOOTPRINT} in the given native CRS, with {@link #PIXEL_SIZE} pixels */
    private static StubLayerReader footprintLayer(String crsCode) throws Exception {
        CoordinateReferenceSystem crs = CRS.decode(crsCode);
        return StubLayerReader.centeredOn(crs, FOOTPRINT.transform(crs, true, 20), PIXEL_SIZE);
    }

    /** A 1000 x 1000 pixels layer in WGS84 covering the given envelope */
    private static StubLayerReader geographicLayer(ReferencedEnvelope envelope) {
        return new StubLayerReader(DefaultGeographicCRS.WGS84, envelope, 1000, 1000);
    }

    private static GeneralParameterValue[] classicResolution() {
        ParameterValue<Boolean> accurate = ImageMosaicFormat.ACCURATE_RESOLUTION.createValue();
        accurate.setValue(false);
        return new GeneralParameterValue[] {accurate};
    }

    private static GridEnvelope2D gridRange(int width, int height) {
        return new GridEnvelope2D(0, 0, width, height);
    }

    private static void assertCloseToOutputPixel(StubLayerReader reader, ReferencedEnvelope mapExtent, int mapSize)
            throws Exception {
        assertCloseToOutputPixel(reader, mapExtent, mapSize, null);
    }

    /**
     * Renders a square map of {@code mapSize} pixels over {@code mapExtent} with the given read parameters, then checks
     * that the read resolution is within a factor 2 of the output pixel size over the layer, on both axes.
     */
    private static void assertCloseToOutputPixel(
            StubLayerReader reader, ReferencedEnvelope mapExtent, int mapSize, GeneralParameterValue[] params)
            throws Exception {
        double[] resolution = readResolution(reader, mapExtent, mapSize, params);
        double[] outputPixel = outputPixelSize(mapExtent, mapSize, reader.getCoordinateReferenceSystem());
        for (int i = 0; i < 2; i++) {
            String message = "axis " + i + ", read resolution " + resolution[i] + ", output pixel " + outputPixel[i];
            assertThat(message, resolution[i], greaterThanOrEqualTo(outputPixel[i] / 2));
            assertThat(message, resolution[i], lessThanOrEqualTo(outputPixel[i] * 2));
        }
    }

    /** Reads the layer as GridCoverageRenderer does and returns the resolution of the one read that hits it */
    private static double[] readResolution(
            StubLayerReader reader, ReferencedEnvelope mapExtent, int mapSize, GeneralParameterValue[] params)
            throws Exception {
        GridCoverageReaderHelper helper = new GridCoverageReaderHelper(
                reader,
                new Rectangle(mapSize, mapSize),
                mapExtent,
                Interpolation.getInstance(Interpolation.INTERP_NEAREST),
                null);
        ProjectionHandler handler = ProjectionHandlerFinder.getHandler(
                helper.getReadEnvelope(), reader.getCoordinateReferenceSystem(), true);
        if (handler instanceof WrappingProjectionHandler wrapping) {
            wrapping.setDatelineWrappingCheckEnabled(false);
        }
        helper.readCoverages(params, handler);

        ReferencedEnvelope layerEnvelope = ReferencedEnvelope.reference(reader.getOriginalEnvelope());
        List<GridGeometry2D> hits = reader.requests.stream()
                .filter(gg -> layerEnvelope.intersects((BoundingBox) ReferencedEnvelope.reference(gg.getEnvelope2D())))
                .distinct()
                .toList();
        assertEquals("distinct reads hitting the layer", 1, hits.size());
        GridGeometry2D hit = hits.get(0);
        ReferencedEnvelope readEnvelope = ReferencedEnvelope.reference(hit.getEnvelope2D());
        return new double[] {
            readEnvelope.getWidth() / hit.getGridRange2D().width, readEnvelope.getHeight() / hit.getGridRange2D().height
        };
    }

    /** Native size of one output pixel at the center of {@link #FOOTPRINT} */
    private static double[] outputPixelSize(
            ReferencedEnvelope mapExtent, int mapSize, CoordinateReferenceSystem nativeCRS) throws Exception {
        CoordinateReferenceSystem mapCRS = mapExtent.getCoordinateReferenceSystem();
        double[] center = {FOOTPRINT.getMedian(0), FOOTPRINT.getMedian(1)};
        MathTransform toMap = CRS.findMathTransform(DefaultGeographicCRS.WGS84, mapCRS, true);
        toMap.transform(center, 0, center, 0, 1);
        double halfWidth = mapExtent.getWidth() / mapSize / 2;
        double halfHeight = mapExtent.getHeight() / mapSize / 2;
        ReferencedEnvelope pixel = new ReferencedEnvelope(
                center[0] - halfWidth, center[0] + halfWidth, center[1] - halfHeight, center[1] + halfHeight, mapCRS);
        ReferencedEnvelope nativePixel = pixel.transform(nativeCRS, true, 20);
        return new double[] {nativePixel.getWidth(), nativePixel.getHeight()};
    }

    /**
     * Reduces the 170..210 envelope with a projection handler splitting it at the dateline, into 170..180 on the east
     * side and -180..-150 on the west side.
     */
    private static ReferencedEnvelope reduceAcrossDateline(StubLayerReader reader) throws Exception {
        ReferencedEnvelope envelope = new ReferencedEnvelope(170, 210, -10, 10, DefaultGeographicCRS.WGS84);
        GridCoverageReaderHelper helper = new GridCoverageReaderHelper(
                reader,
                new Rectangle(256, 256),
                envelope,
                Interpolation.getInstance(Interpolation.INTERP_NEAREST),
                null);
        ProjectionHandler handler = new ProjectionHandler(DefaultGeographicCRS.WGS84, (Envelope) null, envelope) {
            @Override
            public Geometry preProcess(Geometry geometry) {
                GeometryFactory gf = geometry.getFactory();
                Polygon east = (Polygon) gf.toGeometry(new ReferencedEnvelope(170, 180, -10, 10, null));
                Polygon west = (Polygon) gf.toGeometry(new ReferencedEnvelope(-180, -150, -10, 10, null));
                return gf.createMultiPolygon(new Polygon[] {east, west});
            }
        };
        return helper.reduceEnvelope(envelope, handler);
    }
}
