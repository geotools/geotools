/*
 * GeoTools - The Open Source Java GIS Toolkit
 * http://geotools.org
 *
 * (C) 2016, Open Source Geospatial Foundation (OSGeo)
 *
 * This library is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation;
 * version 2.1 of the License.
 *
 * This library is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 */

package org.geotools.gce.imagemosaic;

import static org.geotools.referencing.crs.DefaultGeographicCRS.WGS84;
import static org.geotools.util.URLs.fileToUrl;
import static org.hamcrest.CoreMatchers.containsString;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import it.geosolutions.imageio.stream.input.FileImageInputStreamExtImpl;
import java.awt.Color;
import java.awt.Rectangle;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.awt.image.Raster;
import java.awt.image.RenderedImage;
import java.awt.image.WritableRaster;
import java.awt.image.renderable.ParameterBlock;
import java.io.File;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.Vector;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.stream.Collectors;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import org.apache.commons.io.FileUtils;
import org.eclipse.imagen.Interpolation;
import org.eclipse.imagen.PlanarImage;
import org.eclipse.imagen.RenderedOp;
import org.eclipse.imagen.media.imageread.ImageReadDescriptor;
import org.geotools.api.coverage.grid.GridEnvelope;
import org.geotools.api.data.Query;
import org.geotools.api.data.SimpleFeatureSource;
import org.geotools.api.data.Transaction;
import org.geotools.api.feature.simple.SimpleFeature;
import org.geotools.api.filter.And;
import org.geotools.api.filter.Filter;
import org.geotools.api.filter.FilterFactory;
import org.geotools.api.filter.sort.SortBy;
import org.geotools.api.filter.sort.SortOrder;
import org.geotools.api.filter.spatial.BBOX;
import org.geotools.api.geometry.Position;
import org.geotools.api.parameter.GeneralParameterValue;
import org.geotools.api.parameter.ParameterValue;
import org.geotools.api.referencing.FactoryException;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.api.referencing.operation.MathTransform;
import org.geotools.api.referencing.operation.TransformException;
import org.geotools.coverage.grid.GridCoordinates2D;
import org.geotools.coverage.grid.GridCoverage2D;
import org.geotools.coverage.grid.GridEnvelope2D;
import org.geotools.coverage.grid.GridGeometry2D;
import org.geotools.coverage.grid.io.AbstractGridCoverage2DReader;
import org.geotools.coverage.grid.io.AbstractGridFormat;
import org.geotools.coverage.grid.io.DimensionDescriptor;
import org.geotools.coverage.grid.io.GranuleSource;
import org.geotools.coverage.grid.io.GridCoverage2DReader;
import org.geotools.coverage.grid.io.RenamingGranuleSource;
import org.geotools.data.DataUtilities;
import org.geotools.data.DefaultRepository;
import org.geotools.data.shapefile.ShapefileDataStore;
import org.geotools.data.simple.SimpleFeatureCollection;
import org.geotools.data.simple.SimpleFeatureIterator;
import org.geotools.data.store.DecoratingDataStore;
import org.geotools.factory.CommonFactoryFinder;
import org.geotools.feature.visitor.BoundsVisitor;
import org.geotools.filter.text.cql2.CQL;
import org.geotools.gce.imagemosaic.catalog.GranuleCatalog;
import org.geotools.geometry.GeneralBounds;
import org.geotools.geometry.Position2D;
import org.geotools.geometry.jts.ReferencedEnvelope;
import org.geotools.image.test.ImageAssert;
import org.geotools.image.util.ImageUtilities;
import org.geotools.referencing.CRS;
import org.geotools.referencing.crs.DefaultGeographicCRS;
import org.geotools.referencing.operation.matrix.XAffineTransform;
import org.geotools.referencing.operation.projection.MapProjection;
import org.geotools.referencing.operation.transform.ConcatenatedTransform;
import org.geotools.test.TestData;
import org.geotools.util.factory.Hints;
import org.hamcrest.Matchers;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Assert;
import org.junit.BeforeClass;
import org.junit.Ignore;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;

/** Testing whether a simple mosaic correctly has its elements reprojected */
public class HeterogenousCRSTest {

    public static final double DELTA = 1E-6;

    /** Stripe height of the hetero_stripes granule, in UTM metres */
    private static final double STRIPE = 20_000;

    /** About two granule pixels (1 km each), covers nearest neighbor rounding at the stripe edges */
    private static final double EDGE_TOLERANCE = 2_000;

    @Rule
    public TemporaryFolder crsMosaicFolder = new TemporaryFolder();

    @After
    public void resetLocalReproject() {
        Utils.HETEROGENEOUS_LOCAL_REPROJECT = false;
    }

    @BeforeClass
    public static void ignoreReciprocals() throws Exception {
        MapProjection.SKIP_SANITY_CHECKS = true;
    }

    @BeforeClass
    public static void resetReciprocals() throws Exception {
        MapProjection.SKIP_SANITY_CHECKS = false;
    }

    @AfterClass
    public static void cleanupCRS() {
        System.clearProperty("org.geotools.referencing.forceXY");
        CRS.reset("all");
    }

    @BeforeClass
    public static void initCRS() {
        // make sure CRS ordering is correct
        CRS.reset("all");
        System.setProperty("org.geotools.referencing.forceXY", "true");
    }

    @Ignore
    @Test
    public void testHeterogeneousCRS() throws IOException, URISyntaxException, TransformException, FactoryException {
        testMosaic(
                "heterogeneous_crs",
                "location D, crs A",
                "red_blue_results/red_blue_heterogeneous_results.tiff",
                "EPSG:3587");
    }

    @Test
    public void testDiffCRSSorting() throws IOException, URISyntaxException {
        testMosaic(
                "diff_crs_sorting_test",
                "resolution D, crs A",
                "diff_crs_sorting_test_results/results.tiff",
                "EPSG:32610");
    }

    @Test
    public void testWithInterpolation() throws IOException, URISyntaxException {
        ParameterValue<Interpolation> interpolationParam = AbstractGridFormat.INTERPOLATION.createValue();
        interpolationParam.setValue(Interpolation.getInstance(Interpolation.INTERP_BILINEAR));
        testMosaic("diff_crs_sorting_test", "resolution D, crs A", null, "EPSG:32610", interpolationParam);
    }

    @Test
    public void testUpdatingMosaic() throws IOException, URISyntaxException {
        File second = TestData.file(this, "heterogeneous_crs/zblue.tiff");
        File indexer = TestData.file(this, "heterogeneous_crs/indexer.properties");
        File first = TestData.file(this, "heterogeneous_crs/red.tiff");
        File resultsImage = TestData.file(this, "red_blue_results/red_blue_update_test.tiff");

        File testStoreDirectory = crsMosaicFolder.newFolder("updateTest");

        FileUtils.copyFile(first, new File(testStoreDirectory, first.getName()));
        FileUtils.copyFile(indexer, new File(testStoreDirectory, indexer.getName()));

        ImageMosaicReader reader = new ImageMosaicReader(testStoreDirectory);
        File sfdemDest = new File(testStoreDirectory, second.getName());
        FileUtils.copyFile(second, sfdemDest);

        reader.harvest(null, sfdemDest, null);

        GridCoverage2D gc2d = reader.read(new GeneralParameterValue[0]);

        RenderedImage renderImage = gc2d.getRenderedImage();
        ImageAssert.assertEquals(resultsImage, renderImage, 1000);
        reader.dispose();
    }

    private void testMosaic(
            String testLocation,
            String sortOrder,
            String resultLocation,
            String expectedCRS,
            GeneralParameterValue... params)
            throws URISyntaxException, IOException {

        ImageMosaicReader imReader = getTestMosaic(testLocation);

        // check it advertises the mixed crs
        assertEquals("true", imReader.getMetadataValue(GridCoverage2DReader.MULTICRS_READER));

        // hack workaround for the store not being created with a consistent CRS in certain
        // environments.
        assertEquals(CRS.toSRS(imReader.getCoordinateReferenceSystem()), expectedCRS);
        Collection<GeneralParameterValue> finalParamsCollection = new ArrayList<>(Arrays.asList(params));

        // Let's do a sort order to get the correct results
        ParameterValue<String> sortByParam = ImageMosaicFormat.SORT_BY.createValue();
        sortByParam.setValue(sortOrder);

        finalParamsCollection.add(sortByParam);

        GridCoverage2D gc2d = imReader.read(finalParamsCollection.toArray(new GeneralParameterValue[] {}));
        assertEquals(CRS.toSRS(gc2d.getCoordinateReferenceSystem()), expectedCRS);

        RenderedImage renderImage = gc2d.getRenderedImage();
        if (resultLocation != null) {
            File resultsFile = testFile(resultLocation);

            // number 1000 was a bit arbitrary for differences, should account for small differences
            // in interpolation and such, but not the reprojection of the blue tiff. Correct and
            // incorrect images will be pretty similar anyway
            ImageAssert.assertEquals(resultsFile, renderImage, 1000);
        }
        imReader.dispose();
    }

    private ImageMosaicReader getTestMosaic(String testLocation) throws URISyntaxException, IOException {
        URL storeUrl = TestData.url(this, testLocation);

        File testDataFolder = new File(storeUrl.toURI());
        File testDirectory = crsMosaicFolder.newFolder(testLocation);
        FileUtils.copyDirectory(testDataFolder, testDirectory);
        Hints creationHints = new Hints();
        ImageMosaicReader imReader = new ImageMosaicReader(testDirectory, creationHints);
        Assert.assertNotNull(imReader);
        return imReader;
    }

    @Test
    public void testHarvestHeteroUTM() throws Exception {
        File indexer = TestData.file(this, "hetero_utm/indexer.properties");
        File utm32n = TestData.file(this, "hetero_utm/utm32n.tiff");
        File utm33n = TestData.file(this, "hetero_utm/utm33n.tiff");
        File utm32s = TestData.file(this, "hetero_utm/utm32s.tiff");
        File utm33s = TestData.file(this, "hetero_utm/utm33s.tiff");

        File testStoreDirectory = crsMosaicFolder.newFolder("harvestHeteroUtm");
        FileUtils.copyFile(utm32n, new File(testStoreDirectory, utm32n.getName()));
        FileUtils.copyFile(indexer, new File(testStoreDirectory, indexer.getName()));

        // setup reader and check initial status
        ImageMosaicReader reader = new ImageMosaicReader(testStoreDirectory);
        Assert.assertNotNull(reader);
        assertExpectedBounds(new ReferencedEnvelope(11, 12, 0, 1, WGS84), reader);
        assertExpectedMosaic(reader, "hetero_utm_results/topleft.png");

        // update and check
        assertEquals(1, reader.harvest(null, utm33n, null).size());
        assertExpectedBounds(new ReferencedEnvelope(11, 13, 0, 1, WGS84), reader);
        assertExpectedMosaic(reader, "hetero_utm_results/top.png");

        // update and check
        assertEquals(1, reader.harvest(null, utm32s, null).size());
        assertExpectedBounds(new ReferencedEnvelope(11, 13, -1, 1, WGS84), reader);
        assertExpectedMosaic(reader, "hetero_utm_results/top_bottoleft.png");

        // update and check
        assertEquals(1, reader.harvest(null, utm33s, null).size());
        assertExpectedBounds(new ReferencedEnvelope(11, 13, -1, 1, WGS84), reader);
        assertExpectedMosaic(reader, "hetero_utm_results/full.png");

        reader.dispose();
    }

    @Test
    public void testHeteroUTM() throws Exception {
        String testLocation = "hetero_utm";
        URL storeUrl = TestData.url(this, testLocation);

        File testDataFolder = new File(storeUrl.toURI());
        File testDirectory = crsMosaicFolder.newFolder(testLocation);
        FileUtils.copyDirectory(testDataFolder, testDirectory);

        ImageMosaicReader imReader = new ImageMosaicReader(testDirectory, null);
        Assert.assertNotNull(imReader);

        // check we have the expected bounds and CRS
        assertExpectedBounds(new ReferencedEnvelope(11, 13, -1, 1, WGS84), imReader);

        // read a coverage and compare with expected image
        final String expectedResultLocation = "hetero_utm_results/full.png";
        assertExpectedMosaic(imReader, expectedResultLocation);
        imReader.dispose();
    }

    @Test
    public void testReprojectingReader() throws Exception {
        assertDirectReprojection("EPSG\\:4326");
    }

    @Test
    public void testReprojectingReaderGranuleInMosaicCRS() throws Exception {
        // the utm32n granule shares the mosaic CRS, but still needs a warp to the requested CRS
        assertDirectReprojection("EPSG\\:32632");
    }

    private void assertDirectReprojection(String mosaicCRS) throws Exception {
        // direct reprojection is opt-in on 34.x
        Utils.HETEROGENEOUS_LOCAL_REPROJECT = true;
        String testLocation = "hetero_utm";
        URL storeUrl = TestData.url(this, testLocation);

        File testDataFolder = new File(storeUrl.toURI());
        File testDirectory = crsMosaicFolder.newFolder(testLocation);
        FileUtils.copyDirectory(testDataFolder, testDirectory);
        File indexer = new File(testDirectory, "indexer.properties");
        String properties = FileUtils.readFileToString(indexer, StandardCharsets.UTF_8)
                .replace("MosaicCRS=EPSG\\:4326", "MosaicCRS=" + mosaicCRS);
        FileUtils.writeStringToFile(indexer, properties, StandardCharsets.UTF_8);

        // ask for an output in web mercator, different from the mosaic CRS
        CoordinateReferenceSystem webMercator = CRS.decode("EPSG:3857");
        ReferencedEnvelope re = new ReferencedEnvelope(11, 13, -1, 1, WGS84).transform(webMercator, true);
        ParameterValue<GridGeometry2D> ggParam = AbstractGridFormat.READ_GRIDGEOMETRY2D.createValue();
        GridEnvelope2D range = new GridEnvelope2D(0, 0, 512, 512);
        GridGeometry2D gg = new GridGeometry2D(range, re);
        ggParam.setValue(gg);

        // read and check the CRS
        ImageMosaicReader imReader = new ImageMosaicReader(testDirectory, null);
        Assert.assertNotNull(imReader);
        GridCoverage2D coverage = imReader.read(ggParam);
        assertEquals(webMercator, coverage.getCoordinateReferenceSystem());

        // Collect all the warp operations and make sure none is downstream of another one.
        // In other words, make sure the warp from native to requested CRS is direct, without
        // going through the mosaic CRS first then to requested CRS.
        RenderedImage ri = coverage.getRenderedImage();
        Set<RenderedOp> warps = new HashSet<>();
        collectWarpOperations(ri, warps);
        assertEquals(4, warps.size());
        for (RenderedOp warp : warps) {
            assertNull(getDownstreamWarp(warp.getSinks()));
        }

        imReader.dispose();
    }

    @Test
    public void testIndexInGeographicMosaicInUTM() throws Exception {
        File dir = createUTMMosaicOnGeographicIndex("hetero_utm_index", "utm32n.tiff", "utm33n.tiff");
        ImageMosaicReader reader = new ImageMosaicReader(dir, null);
        try {
            // granules, native envelope and grid are all exposed in the mosaic CRS
            CoordinateReferenceSystem utm32 = CRS.decode("EPSG:32632");
            GranuleSource source = reader.getGranules(reader.getGridCoverageNames()[0], true);
            SimpleFeatureCollection granules = source.getGranules(Query.ALL);
            assertTrue(CRS.equalsIgnoreMetadata(utm32, granules.getSchema().getCoordinateReferenceSystem()));
            assertTrue(CRS.equalsIgnoreMetadata(utm32, source.getSchema().getCoordinateReferenceSystem()));
            // coverage views rename the source, retyping its granules to the source schema
            GranuleSource renamed = new RenamingGranuleSource("renamed", source);
            assertEquals(2, DataUtilities.list(renamed.getGranules(Query.ALL)).size());
            ReferencedEnvelope envelope = ReferencedEnvelope.reference(reader.getOriginalEnvelope());
            assertTrue(CRS.equalsIgnoreMetadata(utm32, envelope.getCoordinateReferenceSystem()));
            GridEnvelope range = reader.getOriginalGridRange();
            assertEquals((int) (envelope.getWidth() / 1000), range.getSpan(0));
            assertEquals((int) (envelope.getHeight() / 1000), range.getSpan(1));

            // native read as done by GetFeatureInfo, web mercator one as done by GetMap, both find the granules
            ReferencedEnvelope red = new ReferencedEnvelope(11.25, 11.75, 0.25, 0.75, WGS84);
            assertCenterPixel(reader, red.transform(utm32, true), 255, 0, 0);
            assertCenterPixel(reader, red.transform(CRS.decode("EPSG:3857"), true), 255, 0, 0);

            // aggregated bounds come out in the mosaic CRS too
            GranuleCatalog catalog =
                    reader.getRasterManager(reader.getGridCoverageNames()[0]).getGranuleCatalog();
            String typeName = source.getSchema().getTypeName();
            BoundsVisitor bounds = new BoundsVisitor();
            catalog.computeAggregateFunction(new Query(typeName), bounds);
            // tif envelopes densified to EPSG:4326 at harvest, then moved back to EPSG:32632 vertex by vertex
            assertEnvelope(bounds.getBounds(), 1, 722561.736, -325.903, 945088.633, 110886.104);

            // a caller asking for its own CRS gets it
            Query reprojected = new Query(typeName);
            reprojected.setCoordinateSystemReproject(WGS84);
            ReferencedEnvelope geographic = catalog.getGranules(reprojected).getBounds();
            assertEnvelope(geographic, 1e-6, 10.9996973, -0.0029414, 12.9966323, 1.0007673);

            // filters without a CRS are expressed in the mosaic CRS
            ReferencedEnvelope redUTM = red.transform(utm32, true);
            String geometry = source.getSchema().getGeometryDescriptor().getLocalName();
            Filter noCRS = CommonFactoryFinder.getFilterFactory()
                    .bbox(geometry, redUTM.getMinX(), redUTM.getMinY(), redUTM.getMaxX(), redUTM.getMaxY(), null);
            assertEquals(1, source.getCount(new Query(typeName, noCRS)));
        } finally {
            reader.dispose();
        }
    }

    @Test
    public void testRemoveGranulesInMosaicCRS() throws Exception {
        File dir = createUTMMosaicOnGeographicIndex("hetero_utm_remove", "utm32n.tiff", "utm33n.tiff");
        ImageMosaicReader reader = new ImageMosaicReader(dir, null);
        try {
            GranuleCatalog catalog =
                    reader.getRasterManager(reader.getGridCoverageNames()[0]).getGranuleCatalog();
            String typeName = catalog.getTypeNames()[0];
            // a filter without a CRS is in the mosaic CRS, the index is in EPSG:4326
            ReferencedEnvelope red = new ReferencedEnvelope(11.25, 11.75, 0.25, 0.75, WGS84);
            ReferencedEnvelope redUTM = red.transform(CRS.decode("EPSG:32632"), true);
            FilterFactory ff = CommonFactoryFinder.getFilterFactory();
            Filter noCRS = ff.bbox(ff.property("the_geom"), new ReferencedEnvelope(redUTM, null));
            assertEquals(1, catalog.removeGranules(new Query(typeName, noCRS), Transaction.AUTO_COMMIT));

            SimpleFeatureCollection left = catalog.getGranules(new Query(typeName));
            assertEquals(1, left.size());
            assertThat((String) DataUtilities.first(left).getAttribute("location"), containsString("utm33n"));
        } finally {
            reader.dispose();
        }
    }

    @Test
    public void testHarvestIntoGeographicIndexMosaicInUTM() throws Exception {
        File dir = createUTMMosaicOnGeographicIndex("hetero_utm_harvest", "utm32n.tiff");
        ImageMosaicReader reader = new ImageMosaicReader(dir, null);
        try {
            assertEquals(
                    1,
                    reader.harvest(null, TestData.file(this, "hetero_utm/utm33n.tiff"), null)
                            .size());
            ReferencedEnvelope green = new ReferencedEnvelope(12.25, 12.75, 0.25, 0.75, WGS84);
            assertCenterPixel(reader, green.transform(CRS.decode("EPSG:32632"), true), 0, 255, 0);
        } finally {
            reader.dispose();
        }

        // the harvested footprint is stored in the index CRS, not in the mosaic one
        ShapefileDataStore index = new ShapefileDataStore(
                new File(dir, "hetero_utm_harvest.shp").toURI().toURL());
        try {
            SimpleFeatureCollection harvested =
                    index.getFeatureSource().getFeatures(CQL.toFilter("location LIKE '%utm33n%'"));
            assertEquals(1, harvested.size());
            assertEnvelope(harvested.getBounds(), 1e-6, 11.9995457, -0.0029413, 12.9966323, 1.0007651);
        } finally {
            index.dispose();
        }
    }

    @Test
    public void testIndexInLatLonOrderNotSwapped() throws Exception {
        File dir = crsMosaicFolder.newFolder("hetero_utm_latlon");
        File hetero = TestData.file(this, "hetero_utm");
        FileUtils.copyFileToDirectory(new File(hetero, "indexer.properties"), dir);
        FileUtils.copyFileToDirectory(new File(hetero, "utm32n.tiff"), dir);
        new ImageMosaicReader(dir, null).dispose();
        // same CRS as MosaicCRS=EPSG:4326 but latitude first, as JDBC indexes report it without forced XY
        FileUtils.writeStringToFile(new File(dir, "hetero_utm_latlon.prj"), LAT_LON_WGS84, StandardCharsets.UTF_8);

        ImageMosaicReader reader = new ImageMosaicReader(dir, null);
        try {
            GranuleSource granules = reader.getGranules(reader.getGridCoverageNames()[0], true);
            // footprints are returned as stored, longitude still on the first axis
            ReferencedEnvelope bounds = granules.getGranules(Query.ALL).getBounds();
            assertEnvelope(bounds, 1e-6, 10.9996973, -0.0029414, 11.9967863, 1.0007673);
        } finally {
            reader.dispose();
        }
    }

    private static void assertEnvelope(Envelope actual, double delta, double... expected) {
        double[] corners = {actual.getMinX(), actual.getMinY(), actual.getMaxX(), actual.getMaxY()};
        assertArrayEquals(expected, corners, delta);
    }

    private static final String LAT_LON_WGS84 =
            "GEOGCS[\"WGS 84\", DATUM[\"WGS_1984\", SPHEROID[\"WGS 84\", 6378137, 298.257223563]],"
                    + " PRIMEM[\"Greenwich\", 0], UNIT[\"degree\", 0.017453292519943295],"
                    + " AXIS[\"Latitude\", NORTH], AXIS[\"Longitude\", EAST], AUTHORITY[\"EPSG\", \"4326\"]]";

    /** Builds a mosaic indexed in 4326 out of hetero_utm granules, then switches its CRS and resolution to UTM 32N. */
    private File createUTMMosaicOnGeographicIndex(String name, String... granules) throws Exception {
        File dir = crsMosaicFolder.newFolder(name);
        File source = TestData.file(this, "hetero_utm");
        FileUtils.copyFileToDirectory(new File(source, "indexer.properties"), dir);
        for (String granule : granules) {
            FileUtils.copyFileToDirectory(new File(source, granule), dir);
        }
        new ImageMosaicReader(dir, null).dispose();
        for (String config : List.of(name + ".properties", "indexer.properties")) {
            File file = new File(dir, config);
            String properties = FileUtils.readFileToString(file, StandardCharsets.UTF_8)
                    .replace("MosaicCRS=EPSG\\:4326", "MosaicCRS=EPSG\\:32632")
                    .replaceAll("(?m)^Levels=.*$", "Levels=1000,1000");
            FileUtils.writeStringToFile(file, properties, StandardCharsets.UTF_8);
        }
        return dir;
    }

    private static void assertCenterPixel(GridCoverage2DReader reader, ReferencedEnvelope area, int... expected)
            throws IOException {
        ParameterValue<GridGeometry2D> gg = AbstractGridFormat.READ_GRIDGEOMETRY2D.createValue();
        gg.setValue(new GridGeometry2D(new GridEnvelope2D(0, 0, 16, 16), area));
        GridCoverage2D coverage = reader.read(new GeneralParameterValue[] {gg});
        assertNotNull(coverage);
        try {
            Position center = new Position2D(area.getCoordinateReferenceSystem(), area.getMedian(0), area.getMedian(1));
            int[] pixel = coverage.evaluate(center, (int[]) null);
            // reprojected outputs may carry an extra alpha band
            assertArrayEquals(expected, Arrays.copyOf(pixel, expected.length));
        } finally {
            coverage.dispose(true);
        }
    }

    @Test
    public void testGranuleInMosaicCRSAlignedAcrossTiles() throws Exception {
        // direct reprojection is opt-in on 34.x
        Utils.HETEROGENEOUS_LOCAL_REPROJECT = true;
        // single granule in the mosaic CRS at about 60N, where UTM to web mercator is clearly not affine
        File dir = crsMosaicFolder.newFolder("hetero_stripes");
        FileUtils.copyDirectory(new File(TestData.url(this, "hetero_stripes").toURI()), dir);
        CoordinateReferenceSystem utm32 = CRS.decode("EPSG:32632");
        ReferencedEnvelope granule = new ReferencedEnvelope(300_000, 700_000, 6_600_000, 6_800_000, utm32);

        // two adjacent web mercator tiles, split in the middle of the granule
        ReferencedEnvelope area = granule.transform(CRS.decode("EPSG:3857"), true);
        ReferencedEnvelope left = new ReferencedEnvelope(area);
        left.init(area.getMinX(), area.getMedian(0), area.getMinY(), area.getMaxY());
        ReferencedEnvelope right = new ReferencedEnvelope(area);
        right.init(area.getMedian(0), area.getMaxX(), area.getMinY(), area.getMaxY());
        ImageMosaicReader reader = new ImageMosaicReader(dir, null);
        try {
            GridCoverage2D leftTile = assertStripesAligned(reader, left, utm32);
            GridCoverage2D rightTile = assertStripesAligned(reader, right, utm32);

            // the tiles side by side, for a visual check of the seam
            BufferedImage tiles = new BufferedImage(512, 256, BufferedImage.TYPE_BYTE_GRAY);
            copyTile(leftTile, left, tiles.getRaster().createWritableChild(0, 0, 256, 256, 0, 0, null));
            copyTile(rightTile, right, tiles.getRaster().createWritableChild(256, 0, 256, 256, 0, 0, null));
            ImageAssert.assertEquals(testFile("hetero_stripes_results/tiles.png"), tiles, 100);
        } finally {
            reader.dispose();
        }
    }

    /** Alternates 50 and 200 every {@link #STRIPE} metres of northing */
    private static int stripeValue(double northing) {
        return Math.floorMod((long) Math.floor(northing / STRIPE), 2) == 0 ? 50 : 200;
    }

    /** Copies the pixels of the requested 256x256 tile into the target, leaving out the padding added by the reader */
    private static void copyTile(GridCoverage2D coverage, ReferencedEnvelope tile, WritableRaster target)
            throws TransformException {
        double firstX = tile.getMinX() + tile.getWidth() / 512;
        double firstY = tile.getMaxY() - tile.getHeight() / 512;
        Position2D firstPixel = new Position2D(tile.getCoordinateReferenceSystem(), firstX, firstY);
        GridCoordinates2D origin = coverage.getGridGeometry().worldToGrid(firstPixel);
        target.setRect(-origin.x, -origin.y, coverage.getRenderedImage().getData());
    }

    /**
     * Checks each striped pixel of the tile against the stripe its center falls in, back in the granule CRS, and
     * returns the coverage read
     */
    private GridCoverage2D assertStripesAligned(
            ImageMosaicReader reader, ReferencedEnvelope tile, CoordinateReferenceSystem utm) throws Exception {
        ParameterValue<GridGeometry2D> gg = AbstractGridFormat.READ_GRIDGEOMETRY2D.createValue();
        gg.setValue(new GridGeometry2D(new GridEnvelope2D(0, 0, 256, 256), tile));
        GridCoverage2D coverage = reader.read(new GeneralParameterValue[] {gg});
        Raster raster = coverage.getRenderedImage().getData();
        MathTransform toUTM = CRS.findMathTransform(coverage.getCoordinateReferenceSystem(), utm, true);
        MathTransform gridToUTM =
                ConcatenatedTransform.create(coverage.getGridGeometry().getGridToCRS2D(), toUTM);

        Rectangle bounds = raster.getBounds();
        double[] point = new double[2];
        int checked = 0;
        int misplaced = 0;
        for (int i = 0; i < bounds.width * bounds.height; i++) {
            point[0] = bounds.x + i % bounds.width;
            point[1] = bounds.y + i / bounds.width;
            int value = raster.getSample((int) point[0], (int) point[1], 0);
            // skip nodata, only granule values tell where a pixel landed
            if (value != 50 && value != 200) continue;
            gridToUTM.transform(point, 0, point, 0, 1);
            // pixels close to a stripe edge can go either way
            if (Math.abs(point[1] - Math.round(point[1] / STRIPE) * STRIPE) < EDGE_TOLERANCE) continue;
            checked++;
            if (value != stripeValue(point[1])) misplaced++;
        }
        assertThat(checked, greaterThan(bounds.width * bounds.height / 2));
        assertEquals("Pixels in the wrong stripe in tile " + tile, 0, misplaced);
        return coverage;
    }

    /**
     * Returns the first downstream warp operation found, or null if none
     *
     * @param sinks the sinks to explore
     * @return the warp operation or null
     */
    @SuppressWarnings({"unchecked", "PMD.ReplaceVectorWithList"})
    private RenderedOp getDownstreamWarp(Vector sinks) {
        if (sinks != null) {
            for (RenderedOp sink : (Vector<RenderedOp>) sinks) {
                if (sink.getOperationName().equals("Warp")) {
                    return sink;
                }
                return getDownstreamWarp(sink.getSinks());
            }
        }
        return null;
    }

    @SuppressWarnings("unchecked")
    private void collectWarpOperations(RenderedImage ri, Set<RenderedOp> warps) {
        if (ri instanceof RenderedOp op) {
            if (op.getOperationName().equals("Warp")) {
                warps.add(op);
            }
            op.getSources().forEach(s -> collectWarpOperations((RenderedOp) s, warps));
        }
    }

    @Test
    public void testHeteroBandSelection() throws Exception {
        String testLocation = "hetero_utm";
        URL storeUrl = TestData.url(this, testLocation);

        File testDataFolder = new File(storeUrl.toURI());
        File testDirectory = crsMosaicFolder.newFolder(testLocation);
        FileUtils.copyDirectory(testDataFolder, testDirectory);

        ImageMosaicReader imReader = new ImageMosaicReader(testDirectory, null);
        Assert.assertNotNull(imReader);

        // check we have the expected bounds and CRS
        assertExpectedBounds(new ReferencedEnvelope(11, 13, -1, 1, WGS84), imReader);

        // read the whole dataset with duplicated band selection (which requires EnhancedReadParam)
        ParameterValue<int[]> bands = AbstractGridFormat.BANDS.createValue();
        bands.setValue(new int[] {0, 0});
        // would throw an exception on read
        GridCoverage2D coverage = imReader.read(new GeneralParameterValue[] {bands});
        Assert.assertNotNull(coverage);
        RenderedImage image = coverage.getRenderedImage();
        assertEquals(2, image.getSampleModel().getNumBands());
        assertEquals(2, image.getColorModel().getNumComponents());
        assertEquals(2, image.getTile(0, 0).getNumBands());

        // check source files
        final String fileSource = (String) coverage.getProperty(AbstractGridCoverage2DReader.FILE_SOURCE_PROPERTY);
        assertThat(fileSource, containsString("utm32n.tiff"));
        assertThat(fileSource, containsString("utm32s.tiff"));
        assertThat(fileSource, containsString("utm33n.tiff"));
        assertThat(fileSource, containsString("utm33s.tiff"));

        // cleanup
        coverage.dispose(true);
        imReader.dispose();
    }

    @Test
    public void testConcurrentHeteroUTMH2FullArea() throws Exception {
        runConcurrentHeteroUTMH2(r -> null);
    }

    @Test
    public void testConcurrentHeteroUTMH2Across() throws Exception {
        runConcurrentHeteroUTMH2(r -> {
            ParameterValue<GridGeometry2D> ggp = AbstractGridFormat.READ_GRIDGEOMETRY2D.createValue();
            GridEnvelope range = r.getOriginalGridRange();
            // move read area partially outside
            ReferencedEnvelope bounds = ReferencedEnvelope.reference(r.getOriginalEnvelope());
            bounds.translate(bounds.getWidth() / 2, 0);
            GridGeometry2D gg = new GridGeometry2D(range, bounds);
            ggp.setValue(gg);
            return new GeneralParameterValue[] {ggp};
        });
    }

    @Test
    public void testConcurrentHeteroUTMH2NoGranules() throws Exception {
        runConcurrentHeteroUTMH2(r -> {
            ParameterValue<Filter> filter = ImageMosaicFormat.FILTER.createValue();
            filter.setValue(Filter.EXCLUDE);
            return new GeneralParameterValue[] {filter};
        });
    }

    private void runConcurrentHeteroUTMH2(Function<ImageMosaicReader, GeneralParameterValue[]> parameters)
            throws URISyntaxException, IOException, InterruptedException, java.util.concurrent.ExecutionException,
                    java.util.concurrent.TimeoutException {
        String testLocation = "hetero_utm";
        URL storeUrl = TestData.url(this, testLocation);

        File testDataFolder = new File(storeUrl.toURI());
        File testDirectory = crsMosaicFolder.newFolder(testLocation);
        FileUtils.copyDirectory(testDataFolder, testDirectory);

        // to similate the deadlock we need a connection pool with just one connection,
        // a single request will cause the deadlock in this case (but we try with a pool
        // nevertheless, to be extra sure)
        File datastoreProperties = new File(testDirectory, "datastore.properties");
        try (FileWriter out = new FileWriter(datastoreProperties, StandardCharsets.UTF_8)) {
            out.write("database=hetero_concurrent\n");
            out.write(
                    """
                    SPI=org.geotools.data.h2.H2DataStoreFactory
                    dbtype=h2
                    user=gs
                    passwd=gs
                    Connection\\ timeout=3600
                    max \\connections=1\
                    min \\connections=1""");
            out.flush();
        }

        final ExecutorService executors = Executors.newFixedThreadPool(4);
        ImageMosaicReader reader = new ImageMosaicReader(testDirectory, null);
        try {
            List<Future> futures = new ArrayList<>();
            for (int i = 0; i < 20; i++) {
                Future<GridCoverage2D> future = executors.submit(() -> reader.read(parameters.apply(reader)));
                futures.add(future);
            }
            for (Future future : futures) {
                // just to make sure it cannot get stuck forever, but allow execution on
                // very slow runtimes
                future.get(120, TimeUnit.SECONDS);
            }
        } finally {
            reader.dispose();
        }
    }

    @Test
    public void testHeteroSentinel2() throws Exception {
        String testLocation = "hetero_s2";
        URL storeUrl = TestData.url(this, testLocation);

        File testDataFolder = new File(storeUrl.toURI());
        File testDirectory = crsMosaicFolder.newFolder(testLocation);
        FileUtils.copyDirectory(testDataFolder, testDirectory);

        ImageMosaicReader imReader = new ImageMosaicReader(testDirectory, null);
        Assert.assertNotNull(imReader);

        // read a coverage and compare with expected image
        final String expectedResultLocation = "hetero_s2_results/overlap.png";
        ParameterValue<Color> inputTransparentColor = AbstractGridFormat.INPUT_TRANSPARENT_COLOR.createValue();
        inputTransparentColor.setValue(Color.BLACK);
        ParameterValue<Color> outputTransparentColor = ImageMosaicFormat.OUTPUT_TRANSPARENT_COLOR.createValue();
        outputTransparentColor.setValue(Color.BLACK);

        assertExpectedMosaic(imReader, expectedResultLocation, inputTransparentColor, outputTransparentColor);
        imReader.dispose();
    }

    @Test
    public void testHeteroSentinel2Filtered() throws Exception {
        String testLocation = "hetero_s2";
        URL storeUrl = TestData.url(this, testLocation);

        File testDataFolder = new File(storeUrl.toURI());
        File testDirectory = crsMosaicFolder.newFolder(testLocation);
        FileUtils.copyDirectory(testDataFolder, testDirectory);

        ImageMosaicReader imReader = new ImageMosaicReader(testDirectory, null);
        Assert.assertNotNull(imReader);

        // read a coverage and compare with expected image
        ParameterValue<Color> inputTransparentColor = AbstractGridFormat.INPUT_TRANSPARENT_COLOR.createValue();
        inputTransparentColor.setValue(Color.BLACK);
        ParameterValue<Color> outputTransparentColor = ImageMosaicFormat.OUTPUT_TRANSPARENT_COLOR.createValue();
        outputTransparentColor.setValue(Color.BLACK);
        ParameterValue<GridGeometry2D> ggp = AbstractGridFormat.READ_GRIDGEOMETRY2D.createValue();
        GridEnvelope2D range = new GridEnvelope2D(0, 0, 158, 103);
        GridGeometry2D gg = new GridGeometry2D(
                range,
                new ReferencedEnvelope(11.6834779, 11.8616874, 47.6380806, 47.7542552, CRS.decode("EPSG:4236", true)));
        ggp.setValue(gg);
        ParameterValue<Filter> filter = ImageMosaicFormat.FILTER.createValue();
        filter.setValue(CQL.toFilter("location = 'g1.tif'"));

        final String expectedResultLocation = "hetero_s2_results/filtered.png";
        assertExpectedMosaic(
                imReader, expectedResultLocation, inputTransparentColor, outputTransparentColor, filter, ggp);
        imReader.dispose();
    }

    @Test
    public void testHeteroSentinel2Footprints() throws Exception {
        String testLocation = "hetero_s2_footprints";
        URL storeUrl = TestData.url(this, testLocation);

        File testDataFolder = new File(storeUrl.toURI());
        File testDirectory = crsMosaicFolder.newFolder(testLocation);
        FileUtils.copyDirectory(testDataFolder, testDirectory);

        ImageMosaicReader imReader = new ImageMosaicReader(testDirectory, null);
        Assert.assertNotNull(imReader);

        // read a coverage and compare with expected image
        final String expectedResultLocation = "hetero_s2_results/footprints.png";
        ParameterValue<String> footprintBehavior = AbstractGridFormat.FOOTPRINT_BEHAVIOR.createValue();
        footprintBehavior.setValue("Transparent");

        assertExpectedMosaic(imReader, expectedResultLocation, footprintBehavior);
        imReader.dispose();
    }

    @Test
    public void testHeteroUtmFootprintTransparency() throws Exception {
        String testLocation = "hetero_utm_footprint";
        URL storeUrl = TestData.url(this, testLocation);

        File testDataFolder = new File(storeUrl.toURI());
        File testDirectory = crsMosaicFolder.newFolder(testLocation);
        FileUtils.copyDirectory(testDataFolder, testDirectory);

        ImageMosaicReader imReader = new ImageMosaicReader(testDirectory, null);
        Assert.assertNotNull(imReader);

        // read a coverage and compare with expected image
        final String expectedResultLocation = "hetero_utm_footprint_results/footprints.png";
        ParameterValue<String> footprintBehavior = AbstractGridFormat.FOOTPRINT_BEHAVIOR.createValue();
        footprintBehavior.setValue("Transparent");
        // use sort to get a stable result
        ParameterValue<String> sortBy = ImageMosaicFormat.SORT_BY.createValue();
        sortBy.setValue("location A");

        assertExpectedMosaic(imReader, expectedResultLocation, footprintBehavior, sortBy);
        imReader.dispose();
    }

    @Test
    public void testHeteroCRSDateline() throws IOException, URISyntaxException, TransformException, FactoryException {
        ImageMosaicReader imReader = getTestMosaic("hetero_crs_dateline");
        assertEquals(CRS.toSRS(imReader.getCoordinateReferenceSystem()), "EPSG:4326");

        // read before dateline
        GeneralParameterValue gg1 = buildGridGeometryParameter(
                new ReferencedEnvelope(179, 180, 60, 62, DefaultGeographicCRS.WGS84), 128, 256);
        GridCoverage2D gcBefore = imReader.read(new GeneralParameterValue[] {gg1});
        RenderedImage riBefore = gcBefore.getRenderedImage();
        ImageAssert.assertEquals(testFile("hetero_crs_dateline_results/before.png"), riBefore, 1000);

        // read after the dateline
        GeneralParameterValue ggAfter = buildGridGeometryParameter(
                new ReferencedEnvelope(180, 181, 60, 62, DefaultGeographicCRS.WGS84), 128, 256);
        GridCoverage2D gcAfter = imReader.read(new GeneralParameterValue[] {ggAfter});
        RenderedImage riAfter = gcAfter.getRenderedImage();
        ImageAssert.assertEquals(testFile("hetero_crs_dateline_results/after.png"), riAfter, 1000);

        GranuleSource gs = imReader.getGranules(null, true);
        SimpleFeatureCollection granules = gs.getGranules(Query.ALL);
        try (SimpleFeatureIterator fi = granules.features()) {
            while (fi.hasNext()) {
                SimpleFeature sf = fi.next();
                Geometry geom = (Geometry) sf.getDefaultGeometry();
                // check it did not wrap around the globe
                assertTrue(geom.toText(), geom.getEnvelopeInternal().getWidth() < 3);
            }
        }
        imReader.dispose();
    }

    @Test
    public void testHeteroCRSRasterMask() throws IOException, URISyntaxException, TransformException, FactoryException {
        URL storeUrl = TestData.url(this, "rastermask2");

        File testDataFolder = new File(storeUrl.toURI());
        File testDirectory = crsMosaicFolder.newFolder("hetero_crs_rastermask");
        FileUtils.copyDirectory(testDataFolder, testDirectory);

        // force hetero setup, different CRS for the mosaic
        String indexer =
                """
                GranuleAcceptors=org.geotools.gce.imagemosaic.acceptors.HeterogeneousCRSAcceptorFactory
                GranuleHandler=org.geotools.gce.imagemosaic.granulehandler.ReprojectingGranuleHandlerFactory
                HeterogeneousCRS=true
                MosaicCRS=EPSG\\:3857
                Schema=*the_geom:Polygon,location:String,crs:String""";
        FileUtils.writeStringToFile(new File(testDirectory, "indexer.properties"), indexer, "UTF-8");

        // footprint management
        String footprints = "footprint_source=raster";
        FileUtils.writeStringToFile(new File(testDirectory, "footprints.properties"), footprints, "UTF-8");

        ImageMosaicReader imReader = new ImageMosaicReader(testDirectory, new Hints());
        Assert.assertNotNull(imReader);
        assertEquals(CRS.toSRS(imReader.getCoordinateReferenceSystem()), "EPSG:3857");

        // check it's not empty (used to be)
        final ParameterValue<String> footprintParam = AbstractGridFormat.FOOTPRINT_BEHAVIOR.createValue();
        footprintParam.setValue("Transparent");
        GridCoverage2D coverage = imReader.read(new GeneralParameterValue[] {footprintParam});
        assertNotNull(coverage);
        ImageAssert.assertEquals(testFile("hetero_crs_rastermask.png"), coverage.getRenderedImage(), 1000);
        imReader.dispose();
    }

    GeneralParameterValue buildGridGeometryParameter(ReferencedEnvelope envelope, int width, int height) {
        final ParameterValue<GridGeometry2D> gg = AbstractGridFormat.READ_GRIDGEOMETRY2D.createValue();
        final GridEnvelope2D range = new GridEnvelope2D(0, 0, width, height);
        final GridGeometry2D value = new GridGeometry2D(range, envelope);
        gg.setValue(value);
        return gg;
    }

    private void assertExpectedBounds(ReferencedEnvelope expected, ImageMosaicReader imReader) {
        // the specified CRS has been honored
        assertTrue(CRS.equalsIgnoreMetadata(
                imReader.getCoordinateReferenceSystem(), expected.getCoordinateReferenceSystem()));

        // getting the expected bounds (more or less)
        double EPS = 0.5d / 110; // pixel size is 1km, use half a pixel tolerance
        GeneralBounds envelope = imReader.getOriginalEnvelope();

        assertEquals(expected.getMinX(), envelope.getMinimum(0), EPS);
        assertEquals(expected.getMaxX(), envelope.getMaximum(0), EPS);
        assertEquals(expected.getMinY(), envelope.getMinimum(1), EPS);
        assertEquals(expected.getMaxY(), envelope.getMaximum(1), EPS);
    }

    private void assertExpectedMosaic(
            ImageMosaicReader imReader, final String expectedResultLocation, GeneralParameterValue... params)
            throws IOException {
        GridCoverage2D coverage = imReader.read(params);
        File resultsFile = testFile(expectedResultLocation);
        RenderedImage image = coverage.getRenderedImage();
        ImageAssert.assertEquals(resultsFile, image, 1000);

        // cleanup
        coverage.dispose(true);
    }

    File testFile(String name) {
        return new File("src/test/resources/org/geotools/gce/imagemosaic/test-data/" + name);
    }

    @Test
    public void testCrsResolutionDomains() throws Exception {
        ImageMosaicReader reader = getTestMosaic("diff_crs_sorting_test");
        String coverageName = reader.getGridCoverageNames()[0];

        Map<String, DimensionDescriptor> descriptors = reader.getDimensionDescriptors(coverageName).stream()
                .collect(Collectors.toMap(dd -> dd.getName(), dd -> dd));
        assertEquals(4, descriptors.size());
        DimensionDescriptor crsDescriptor = descriptors.get(DimensionDescriptor.CRS);
        assertNotNull(crsDescriptor);
        assertEquals("crs", crsDescriptor.getStartAttribute());
        DimensionDescriptor resolutionDescriptor = descriptors.get(DimensionDescriptor.RESOLUTION);
        assertNotNull(resolutionDescriptor);
        assertEquals("resolution", resolutionDescriptor.getStartAttribute());
        DimensionDescriptor resolutionXDescriptor = descriptors.get(DimensionDescriptor.RESOLUTION_X);
        assertNotNull(resolutionXDescriptor);
        assertEquals("resX", resolutionXDescriptor.getStartAttribute());
        DimensionDescriptor resolutionYDescriptor = descriptors.get(DimensionDescriptor.RESOLUTION_Y);
        assertNotNull(resolutionYDescriptor);
        assertEquals("resY", resolutionYDescriptor.getStartAttribute());

        GranuleSource granules = reader.getGranules(coverageName, true);
        SimpleFeatureCollection features = granules.getGranules(Query.ALL);
        List<SimpleFeature> featureList = DataUtilities.list(features);
        for (SimpleFeature sf : featureList) {
            String location = (String) sf.getAttribute("location");
            String crs = (String) sf.getAttribute("crs");
            assertEquals("EPSG:32610", crs);
            Double resolution = (Double) sf.getAttribute("resolution");
            Double resX = (Double) sf.getAttribute("resolution");
            Double resY = (Double) sf.getAttribute("resolution");
            // yes, weird difference between file name and resolution, resolution here comes
            // from a gdalinfo run on the files
            if (location.startsWith("32km")) {
                assertEquals(17550, resolution, 10d);
                assertEquals(17550, resX, 10d);
                assertEquals(17550, resY, 10d);
            } else if (location.startsWith("16km")) {
                assertEquals(8712, resolution, 10d);
                assertEquals(8712, resX, 10d);
                assertEquals(8712, resY, 10d);
            }
        }
        reader.dispose();
    }

    @Test
    public void testExistingSchemaWithCrsAttribute() throws Exception {
        // prepare test data and let it run once
        String testLocation = "hetero_utm";
        URL storeUrl = TestData.url(this, testLocation);

        File testDataFolder = new File(storeUrl.toURI());
        File testDirectory = crsMosaicFolder.newFolder(testLocation);
        FileUtils.copyDirectory(testDataFolder, testDirectory);

        ImageMosaicReader imReader = new ImageMosaicReader(testDirectory, null);
        GridCoverage2D coverage = imReader.read();
        if (coverage.getRenderedImage() instanceof PlanarImage) {
            ImageUtilities.disposePlanarImageChain((PlanarImage) coverage.getRenderedImage());
        }
        coverage.dispose(true);
        imReader.dispose();

        // append the CrsAttribute to the indexer.properties
        try (FileWriter out = new FileWriter(new File(testDirectory, "hetero_utm.properties"), true)) {
            out.write("UseExistingSchema=true\n");
            out.write("CrsAttribute=crs\n");
            out.flush();
        }

        // now rebuild mosaic (used to fail)
        imReader = new ImageMosaicReader(testDirectory, null);
        imReader.dispose();
    }

    @Test
    public void testHeteroExternalOverviews() throws Exception {
        String testLocation = "hetero_s2_ovr";
        URL storeUrl = TestData.url(this, testLocation);

        File testDataFolder = new File(storeUrl.toURI());
        File testDirectory = crsMosaicFolder.newFolder(testLocation);
        FileUtils.copyDirectory(testDataFolder, testDirectory);

        ImageMosaicReader imReader = new ImageMosaicReader(testDirectory, null);
        Assert.assertNotNull(imReader);

        // check what gets used for source file for native resolution
        List<String> filesNativeRes = getSourceFilesForParams(imReader);
        assertThat(filesNativeRes, containsInAnyOrder("g1.tif", "g2.tif", "g4.tif", "g3.tif"));

        // check what gets used for source file at half resolution
        ParameterValue<GridGeometry2D> ggp = AbstractGridFormat.READ_GRIDGEOMETRY2D.createValue();
        GridEnvelope originalRange = imReader.getOriginalGridRange();
        GridEnvelope readRange = new GridEnvelope2D(0, 0, originalRange.getSpan(0) / 4, originalRange.getSpan(1) / 4);
        GridGeometry2D gg = new GridGeometry2D(readRange, imReader.getOriginalEnvelope());
        ggp.setValue(gg);
        List<String> filesExtOvr = getSourceFilesForParams(imReader, ggp);
        assertThat(filesExtOvr, containsInAnyOrder("g1.tif.ovr", "g2.tif.ovr", "g4.tif.ovr", "g3.tif.ovr"));

        imReader.dispose();
    }

    @Test
    public void testHeteroExternalOverviewsInNativeCRS() throws Exception {
        String testLocation = "hetero_s2_ovr";
        URL storeUrl = TestData.url(this, testLocation);
        File testDirectory = crsMosaicFolder.newFolder(testLocation);
        FileUtils.copyDirectory(new File(storeUrl.toURI()), testDirectory);

        ImageMosaicReader imReader = new ImageMosaicReader(testDirectory, null);
        Assert.assertNotNull(imReader);

        // All granules are EPSG:32632; mosaic CRS is 4326.
        // Requesting in UTM32N at 1/4 resolution forces overview use (levelIndex > 0)
        // on the same-CRS path — the bug in ReadParamsController would produce wrong subsampling.
        CoordinateReferenceSystem utm32n = CRS.decode("EPSG:32632", true);
        ReferencedEnvelope env4326 = ReferencedEnvelope.reference(imReader.getOriginalEnvelope());
        ReferencedEnvelope envUtm = env4326.transform(utm32n, true);
        GridEnvelope originalRange = imReader.getOriginalGridRange();
        GridEnvelope2D readRange = new GridEnvelope2D(0, 0, originalRange.getSpan(0) / 4, originalRange.getSpan(1) / 4);

        ParameterValue<GridGeometry2D> ggp = AbstractGridFormat.READ_GRIDGEOMETRY2D.createValue();
        ggp.setValue(new GridGeometry2D(readRange, envUtm));

        GridCoverage2D coverage = imReader.read(new GeneralParameterValue[] {ggp});
        assertNotNull(coverage);
        assertTrue(CRS.equalsIgnoreMetadata(utm32n, coverage.getCoordinateReferenceSystem()));

        // resolution ~4× native (100m) = ~400m; 50m tolerance
        AffineTransform tx = (AffineTransform) coverage.getGridGeometry().getGridToCRS();
        assertEquals(400, XAffineTransform.getScaleX0(tx), 50);
        assertEquals(400, XAffineTransform.getScaleY0(tx), 50);

        imReader.dispose();
    }

    public List<String> getSourceFilesForParams(ImageMosaicReader imReader, GeneralParameterValue... params)
            throws IOException {
        GridCoverage2D coverage = imReader.read(params);
        RenderedImage ri = coverage.getRenderedImage();
        return getInputFileNames(ri);
    }

    @SuppressWarnings("PMD.CloseResource") // image stream closed along the reader
    private List<String> getInputFileNames(RenderedImage inputImage) {
        List<String> files = new ArrayList<>();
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
                        if (source instanceof RenderedImage image) {
                            List<String> piFiles = getInputFileNames(image);
                            files.addAll(piFiles);
                        }
                    }
                }
            } else {
                // grab the streams from the reader, the particular implementation being
                // used has an accessor for the source files
                Object imageReader = inputImage.getProperty(ImageReadDescriptor.PROPERTY_NAME_IMAGE_READER);
                if (imageReader != null && imageReader instanceof ImageReader reader) {
                    final ImageInputStream stream = (ImageInputStream) reader.getInput();
                    if (stream instanceof FileImageInputStreamExtImpl fis) {
                        File file = fis.getFile();
                        files.add(file.getName());
                    }
                }
            }
        }
        return files;
    }

    @Test
    public void testHeterogeneousCRSReadInGranulesCRS() throws Exception {

        // Sample mosaic is made of 3 different UTM zones and mosaicCRS is 4326.
        // Each granule is filled with a color and have a white stripe in the middle.
        // red: EPSG:32631
        // green: EPSG:32632
        // blue: EPSG:32633
        String testLocation = "heterogeneous_crs_2";
        URL storeUrl = TestData.url(this, testLocation);

        File testDataFolder = new File(storeUrl.toURI());
        File testDirectory = crsMosaicFolder.newFolder(testLocation);
        FileUtils.copyDirectory(testDataFolder, testDirectory);

        ImageMosaicReader imReader = new ImageMosaicReader(testDirectory, null);
        CoordinateReferenceSystem utmZone32N = CRS.decode("EPSG:32632", true);
        GeneralBounds envelope = new GeneralBounds(new double[] {150000, 600000}, new double[] {850000, 1200000});
        envelope.setCoordinateReferenceSystem(utmZone32N);
        GridEnvelope2D gridRange = new GridEnvelope2D(0, 0, 700, 600);

        // Setting up an UTM gridGeometry
        GridGeometry2D readingGridGeometry = new GridGeometry2D(gridRange, envelope);
        ParameterValue<GridGeometry2D> ggParam = AbstractGridFormat.READ_GRIDGEOMETRY2D.createValue();
        ggParam.setValue(readingGridGeometry);

        // Test the metadata value
        String epsgCodes = imReader.getMetadataValue(AbstractGridCoverage2DReader.MULTICRS_EPSGCODES);

        // The reader supports EPSG:32632
        assertTrue(epsgCodes.contains("EPSG:32632"));
        assertTrue(Utils.isSupportedCRS(imReader, utmZone32N));

        ParameterValue<Boolean> useAlternativeCRS = ImageMosaicFormat.OUTPUT_TO_ALTERNATIVE_CRS.createValue();
        useAlternativeCRS.setValue(true);
        GridCoverage2D gc = imReader.read(new GeneralParameterValue[] {ggParam, useAlternativeCRS});

        // Check that the output is in the requested CRS (no 4326 anymore)
        assertTrue(CRS.equalsIgnoreMetadata(utmZone32N, gc.getCoordinateReferenceSystem()));
        MathTransform transform = gc.getGridGeometry().getGridToCRS();
        AffineTransform tx = (AffineTransform) transform;

        // Check that we are getting the original resolution
        // of the granule in that projection
        assertEquals(1000, XAffineTransform.getScaleX0(tx), DELTA);
        assertEquals(1000, XAffineTransform.getScaleY0(tx), DELTA);

        RenderedImage ri = gc.getRenderedImage();
        Map<String, Set<RenderedOp>> operationsGroups = new HashMap<>();
        groupOperations(ri, operationsGroups);
        // Check that all the 3 granules have been read but only 2
        // of them have been warped
        Set<RenderedOp> imageReads = operationsGroups.get("ImageRead");
        Set<RenderedOp> warps = operationsGroups.get("Warp");
        int granulesRead = imageReads.size();
        assertEquals(3, granulesRead);
        assertEquals(2, warps.size());
        for (RenderedOp warp : warps) {
            removeImagesBeingWarped(warp, imageReads);
        }
        // get the only imageRead not being warped along the chain
        assertEquals(1, imageReads.size());
        RenderedOp unwarpedImage = imageReads.iterator().next();
        final ParameterBlock block = unwarpedImage.getParameterBlock();
        List<Object> paramValues = block.getParameters();
        // The green.tif is the image with native CRS = 32632 so the only one not being reprojected
        assertTrue(((FileImageInputStreamExtImpl) paramValues.get(0))
                .getFile()
                .getAbsolutePath()
                .contains("green.tif"));
        imReader.dispose();
    }

    private void removeImagesBeingWarped(RenderedOp image, Set<RenderedOp> imageReads) {
        List sources = image.getSources();
        Iterator it = sources.iterator();
        while (it.hasNext()) {
            Object source = it.next();
            if (source instanceof RenderedOp op) {
                String opName = op.getOperationName();
                if (opName.equalsIgnoreCase("ImageRead")) {
                    imageReads.remove(op);
                    return;
                } else {
                    removeImagesBeingWarped(op, imageReads);
                }
            }
        }
    }

    private void groupOperations(Object ri, Map<String, Set<RenderedOp>> operationsSet) {
        if (ri instanceof RenderedOp op) {
            String opName = op.getOperationName();
            Set<RenderedOp> set = operationsSet.get(opName);
            if (set == null) {
                set = new HashSet<>();
            }
            set.add(op);
            operationsSet.put(opName, set);
            List sources = op.getSources();
            Iterator it = sources.iterator();
            while (it.hasNext()) {
                Object source = it.next();
                groupOperations(source, operationsSet);
            }
        }
    }

    @Test
    public void testNativeEnvelope() throws Exception {
        String testLocation = "heterogeneous_crs_2";
        URL storeUrl = TestData.url(this, testLocation);

        File testDataFolder = new File(storeUrl.toURI());
        File testDirectory = crsMosaicFolder.newFolder(testLocation);
        FileUtils.copyDirectory(testDataFolder, testDirectory);

        ImageMosaicReader imReader = new ImageMosaicReader(testDirectory, null);
        GranuleSource source = imReader.getGranules(imReader.getGridCoverageNames()[0], true);

        // no decoration requested, no time should be spent adding native bounds
        SimpleFeatureCollection fc = source.getGranules(Query.ALL);
        try (SimpleFeatureIterator fi = fc.features()) {
            while (fi.hasNext()) {
                SimpleFeature f = fi.next();
                assertThat(f.getUserData(), not(hasKey(GranuleSource.NATIVE_BOUNDS_KEY)));
            }
        }

        // decoration requested this time
        Query q = new Query();
        q.getHints().put(GranuleSource.NATIVE_BOUNDS, true);
        SimpleFeatureCollection fcb = source.getGranules(q);
        try (SimpleFeatureIterator fi = fcb.features()) {
            while (fi.hasNext()) {
                SimpleFeature f = fi.next();
                assertThat(f.getUserData(), hasKey(GranuleSource.NATIVE_BOUNDS_KEY));
                // check the native bounds are reported in the native CRS
                String crs = (String) f.getAttribute("crs");
                ReferencedEnvelope envelope =
                        (ReferencedEnvelope) f.getUserData().get(GranuleSource.NATIVE_BOUNDS_KEY);
                assertTrue(CRS.equalsIgnoreMetadata(CRS.decode(crs, true), envelope.getCoordinateReferenceSystem()));
            }
        }
    }

    @Test
    public void testHeteroSentinel2DryRun() throws Exception {
        String testLocation = "hetero_s2";
        URL storeUrl = TestData.url(this, testLocation);

        File testDataFolder = new File(storeUrl.toURI());
        File testDirectory = crsMosaicFolder.newFolder(testLocation);
        FileUtils.copyDirectory(testDataFolder, testDirectory);

        // create a reader so that the shapefile store is generated
        ImageMosaicReader imReader = new ImageMosaicReader(testDirectory, null);
        Assert.assertNotNull(imReader);
        imReader.dispose();

        // setup the datastore.properties wit the store name
        final String TEST_STORE = "testStore";
        File dsProperties = new File(testDirectory, "datastore.properties");
        Properties properties = new Properties();
        properties.put(Utils.Prop.STORE_NAME, "testStore");
        try (FileOutputStream fos = new FileOutputStream(dsProperties)) {
            properties.store(fos, null);
        }

        // wrap the shapefile store with one that records the Queries being used
        URL shapefileURL = fileToUrl(new File(testDirectory, "hetero_s2.shp"));
        ShapefileDataStore ds = new ShapefileDataStore(shapefileURL);
        List<Query> queries = new ArrayList<>();
        AtomicBoolean recordQueries = new AtomicBoolean(false);
        DecoratingDataStore decoratingStore = new DecoratingDataStore(ds) {
            @Override
            public SimpleFeatureSource getFeatureSource(String typeName) throws IOException {
                SimpleFeatureSource source = super.getFeatureSource(typeName);
                if (recordQueries.get()) {
                    return new QueryCollectingFeatureSource(source, queries);
                }
                return source;
            }
        };

        // setup and pass the repository
        DefaultRepository repository = new DefaultRepository();
        repository.register(TEST_STORE, decoratingStore);

        ImageMosaicReader repoReader = new ImageMosaicReader(testDirectory, new Hints(Hints.REPOSITORY, repository));

        // setup a grid geometry matching data, but a filter that won't let tiles be loaded
        ParameterValue<GridGeometry2D> ggp = AbstractGridFormat.READ_GRIDGEOMETRY2D.createValue();
        GridEnvelope2D range = new GridEnvelope2D(0, 0, 158, 103);
        GridGeometry2D gg = new GridGeometry2D(
                range,
                new ReferencedEnvelope(11.6834779, 11.8616874, 47.6380806, 47.7542552, CRS.decode("EPSG:4236", true)));
        ggp.setValue(gg);
        ParameterValue<Filter> filter = ImageMosaicFormat.FILTER.createValue();
        filter.setValue(CQL.toFilter("location = 'IAmNotThere.tif'"));

        // record queries only during the read
        recordQueries.set(true);
        GridCoverage2D coverage = repoReader.read(new GeneralParameterValue[] {ggp, filter});
        recordQueries.set(false);
        if (coverage != null) coverage.dispose(true);
        repoReader.dispose();
        repository.dataStore(TEST_STORE).dispose();

        // check the last query did not have the sorting (it's the dry run),
        // but the second to last, which was the first attempt load the granules, did
        // (a bit fragile, but don't have a better idea)
        int size = queries.size();
        Query dryRunQuery = queries.get(size - 1);
        // dry run, no sorting, just spatial filtering
        assertNull(dryRunQuery.getSortBy());
        assertThat(dryRunQuery.getFilter(), Matchers.instanceOf(BBOX.class));
        // data access query, also attribute filtering and sorting present
        Query dataQuery = queries.get(size - 2);
        FilterFactory ff = CommonFactoryFinder.getFilterFactory();
        assertArrayEquals(new SortBy[] {ff.sort("crs", SortOrder.ASCENDING)}, dataQuery.getSortBy());
        assertThat(dataQuery.getFilter(), Matchers.instanceOf(And.class));
    }

    /**
     * Checks heteroCRS mosaic composition works even with property selection (e.g., the crs property is preserved)
     *
     * @throws Exception
     */
    @Test
    public void testHeteroPropertySelection() throws Exception {
        String testLocation = "hetero_utm";
        URL storeUrl = TestData.url(this, testLocation);

        File testDataFolder = new File(storeUrl.toURI());
        File testDirectory = crsMosaicFolder.newFolder(testLocation);
        FileUtils.copyDirectory(testDataFolder, testDirectory);

        // set up property selection
        File indexerFile = new File(testDirectory, "indexer.properties");
        Properties props = new Properties();
        try (FileReader in = new FileReader(indexerFile, StandardCharsets.UTF_8)) {
            props.load(in);
        }
        props.put(Utils.Prop.PROPERTY_SELECTION, "true");
        try (FileWriter out = new FileWriter(indexerFile, StandardCharsets.UTF_8)) {
            props.store(out, null);
        }

        ImageMosaicReader imReader = new ImageMosaicReader(testDirectory, null);
        Assert.assertNotNull(imReader);

        // check we have the expected bounds and CRS
        assertExpectedBounds(new ReferencedEnvelope(11, 13, -1, 1, WGS84), imReader);

        // read a coverage and compare with expected image
        final String expectedResultLocation = "hetero_utm_results/full.png";
        assertExpectedMosaic(imReader, expectedResultLocation);

        // check the granule descriptors have it all
        RasterManager rm = imReader.getRasterManager("hetero_utm");
        assertTrue(rm.getConfiguration().getCatalogConfigurationBean().isPropertySelectionEnabled());
        GranuleCatalog catalog = rm.getGranuleCatalog();
        catalog.getGranuleDescriptors(new Query("hetero_utm"), (granule, feature) -> {
            assertNotNull(feature.getProperty("crs"));
            assertNotNull(granule.getOriginator().getProperty("crs"));
        });

        // done
        imReader.dispose();
    }
}
