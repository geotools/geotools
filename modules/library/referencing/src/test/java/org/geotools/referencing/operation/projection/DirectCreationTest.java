/*
 *    GeoTools - The Open Source Java GIS Toolkit
 *    http://geotools.org
 *
 *    (C) 2003-2008, Open Source Geospatial Foundation (OSGeo)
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
package org.geotools.referencing.operation.projection;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.geotools.api.geometry.Position;
import org.geotools.api.parameter.ParameterDescriptorGroup;
import org.geotools.api.parameter.ParameterValueGroup;
import org.geotools.api.referencing.FactoryException;
import org.geotools.api.referencing.NoSuchIdentifierException;
import org.geotools.api.referencing.operation.MathTransform;
import org.geotools.api.referencing.operation.MathTransformFactory;
import org.geotools.api.referencing.operation.TransformException;
import org.geotools.geometry.Position2D;
import org.geotools.parameter.ParameterWriter;
import org.geotools.referencing.AbstractIdentifiedObject;
import org.geotools.referencing.ReferencingFactoryFinder;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/**
 * Tests projection equations as well as the integration with {@link MathTransformFactory}. Projections are tested
 * through creation and testing of {@link MathTransform} objects; no
 * {@link org.geotools.api.referencing.operation.Projection} are created here.
 *
 * <p>The spherical tests here tests real spheres (tests in {@code "Simple"} test scripts are not exactly spherical).
 *
 * @version $Id$
 * @author Rueben Schulz
 */
public final class DirectCreationTest {
    /**
     * Set to {@code true} for printing some informations to standard output while performing tests. Consider this field
     * as constants after the application launch.
     */
    private static boolean VERBOSE = false;

    /** Tolerance for test when units are degrees. */
    private static final double[] TOL_DEG = {1E-6, 1E-6};

    /** Tolerance for test when units are metres. */
    private static final double[] TOL_M = {1E-2, 1E-2};

    /** factory to use to create projection transforms */
    private MathTransformFactory mtFactory;

    /** Set up common objects used by all tests. */
    @Before
    public void setUp() {
        mtFactory = ReferencingFactoryFinder.getMathTransformFactory(null);
    }

    /** Release common objects used by all tests. */
    @After
    public void tearDown() {
        mtFactory = null;
    }

    /**
     * Check if two coordinate points are equals, in the limits of the specified tolerance vector.
     *
     * @param expected The expected coordinate point.
     * @param actual The actual coordinate point.
     * @param tolerance The tolerance vector. If this vector length is smaller than the number of dimension of <code>
     *     actual</code>, then the last tolerance value will be reused for all extra dimensions.
     */
    private static void assertPositionEquals(final Position expected, final Position actual, final double[] tolerance) {
        final int dimension = actual.getDimension();
        final int lastToleranceIndex = tolerance.length - 1;
        assertEquals("The coordinate point doesn't have the expected dimension", expected.getDimension(), dimension);
        for (int i = 0; i < dimension; i++) {
            assertEquals(
                    "Mismatch for ordinate " + i + " (zero-based):",
                    expected.getOrdinate(i),
                    actual.getOrdinate(i),
                    tolerance[Math.min(i, lastToleranceIndex)]);
        }
    }

    /** Helper method to test transform from a source to a target point. Coordinate points are (x,y) or (long, lat) */
    private static void doTransform(Position source, Position target, MathTransform transform)
            throws TransformException {
        doTransform(source, target, transform, TOL_M);
    }

    /** Helper method to test transform from a source to a target point. Coordinate points are (x,y) or (long, lat) */
    private static void doTransform(Position source, Position target, MathTransform transform, final double[] tolerance)
            throws TransformException {
        Position calculated = transform.transform(source, null);
        assertPositionEquals(target, calculated, tolerance);

        // The inverse
        target = source;
        source = calculated;
        calculated = transform.inverse().transform(source, null);
        assertPositionEquals(target, calculated, TOL_DEG);
    }

    /** Print parameters for the specified projection. Used to see the if parameters for a transform are correct. */
    private void printParameters(final String proj) throws NoSuchIdentifierException {
        final ParameterValueGroup values = mtFactory.getDefaultParameters(proj);
        ParameterWriter.print(values.getDescriptor());
    }

    /** Some tests for the Equidistant Cylindrical projection. */
    @Test
    public void testEquidistantCylindrical() throws FactoryException, TransformException {

        ///////////////////////////////////////
        // Equidistant_Cylindrical tests     //
        ///////////////////////////////////////
        if (VERBOSE) {
            printParameters("Equidistant_Cylindrical");
        }

        // approx bristol UK
        ParameterValueGroup params = mtFactory.getDefaultParameters("Equidistant_Cylindrical");
        params.parameter("semi_major").setValue(6378137);
        params.parameter("semi_minor").setValue(6378137);
        params.parameter("central_meridian").setValue(0.000);
        params.parameter("standard_parallel_1").setValue(0.000);
        params.parameter("false_easting").setValue(0.0);
        params.parameter("false_northing").setValue(0.0);
        MathTransform transform = mtFactory.createParameterizedTransform(params);
        doTransform(new Position2D(-2.5, 51.37), new Position2D(-278298.73, 5718482.24), transform);
    }

    /** Some tests for the Mercator Projection. */
    @Test
    public void testMercator() throws FactoryException, TransformException {

        ///////////////////////////////////////
        // Mercator_1SP tests                //
        ///////////////////////////////////////
        if (VERBOSE) {
            printParameters("Mercator_1SP");
        }

        // epsg example (p. 26)
        ParameterValueGroup params = mtFactory.getDefaultParameters("Mercator_1SP");
        params.parameter("semi_major").setValue(6377397.155);
        params.parameter("semi_minor").setValue(6356078.963);
        params.parameter("central_meridian").setValue(110.000);
        params.parameter("scale_factor").setValue(0.997);
        params.parameter("false_easting").setValue(3900000.0);
        params.parameter("false_northing").setValue(900000.0);
        MathTransform transform = mtFactory.createParameterizedTransform(params);
        doTransform(new Position2D(120.0, -3.0), new Position2D(5009726.58, 569150.82), transform);

        // spherical test (Snyder p. 266)
        params.parameter("semi_major").setValue(1.0);
        params.parameter("semi_minor").setValue(1.0);
        params.parameter("central_meridian").setValue(-180.0);
        params.parameter("scale_factor").setValue(1.0);
        params.parameter("false_easting").setValue(0.0);
        params.parameter("false_northing").setValue(0.0);
        transform = mtFactory.createParameterizedTransform(params);
        doTransform(new Position2D(-75.0, 35.0), new Position2D(1.8325957, 0.6528366), transform);

        // spherical test 2 (original units for target were feet)
        params.parameter("semi_major").setValue(6370997.0);
        params.parameter("semi_minor").setValue(6370997.0);
        params.parameter("central_meridian").setValue(0.0);
        params.parameter("scale_factor").setValue(1.0);
        params.parameter("false_easting").setValue(0.0);
        params.parameter("false_northing").setValue(0.0);
        transform = mtFactory.createParameterizedTransform(params);
        doTransform(
                new Position2D(-123.1, 49.2166666666), new Position2D(-13688089.02443480, 6304639.84599441), transform);

        // ellipsoidal with latitude of origin not zero, (simone)
        params.parameter("semi_major").setValue(6378137.0);
        params.parameter("semi_minor").setValue(6356752.314245);
        params.parameter("latitude_of_origin").setValue(38.0);
        params.parameter("central_meridian").setValue(3.03);
        params.parameter("scale_factor").setValue(1.0);
        params.parameter("false_easting").setValue(0.0);
        params.parameter("false_northing").setValue(0.0);
        transform = mtFactory.createParameterizedTransform(params);
        doTransform(
                new Position2D(4.999999999999999, 26.996561536844165),
                new Position2D(173029.94823812644, 2448819.342941506),
                transform);

        ///////////////////////////////////////
        // Mercator_2SP tests                //
        ///////////////////////////////////////
        if (VERBOSE) {
            printParameters("Mercator_2SP");
        }
        // epsg p25. Note FE and FN are wrong in guide 7. Correct in epsg database v6.3.
        params = mtFactory.getDefaultParameters("Mercator_2SP");
        params.parameter("semi_major").setValue(6378245.000);
        params.parameter("semi_minor").setValue(6356863.019);
        params.parameter("central_meridian").setValue(51.0);
        params.parameter("standard_parallel_1").setValue(42.0);
        params.parameter("false_easting").setValue(0.0);
        params.parameter("false_northing").setValue(0.0);
        transform = mtFactory.createParameterizedTransform(params);
        doTransform(new Position2D(53.0, 53.0), new Position2D(165704.29, 5171848.07), transform);

        // a spherical case (me)
        params = mtFactory.getDefaultParameters("Mercator_2SP");
        params.parameter("semi_major").setValue(6370997.0);
        params.parameter("semi_minor").setValue(6370997.0);
        params.parameter("central_meridian").setValue(180.0);
        params.parameter("standard_parallel_1").setValue(60.0);
        params.parameter("false_easting").setValue(-500000.0);
        params.parameter("false_northing").setValue(-1000000.0);
        transform = mtFactory.createParameterizedTransform(params);
        doTransform(new Position2D(-123.1, 49.2166666666), new Position2D(2663494.1734, 2152319.9230), transform);
    }

    /** Some tests for the Oblique Mercator Projection. */
    @Test
    public void testObliqueMercator() throws FactoryException, TransformException {
        if (VERBOSE) {
            printParameters("Oblique Mercator");
        }

        ParameterValueGroup params = mtFactory.getDefaultParameters("Oblique Mercator");
        setObliqueMercatorParameter(params);
        MathTransform transform = mtFactory.createParameterizedTransform(params);
        assertEquals(transform.getClass(), ObliqueMercator.class);
        assertEquals(transform, new ObliqueMercator(params));
        ParameterDescriptorGroup descriptor = ((MapProjection) transform).getParameterDescriptors();
        assertTrue(AbstractIdentifiedObject.nameMatches(descriptor, "Oblique Mercator"));
        assertFalse(AbstractIdentifiedObject.nameMatches(descriptor, "Hotine Oblique Mercator"));
        final MathTransform standard = transform;

        params = mtFactory.getDefaultParameters("Hotine Oblique Mercator");
        setObliqueMercatorParameter(params);
        transform = mtFactory.createParameterizedTransform(params);
        assertEquals(transform.getClass(), HotineObliqueMercator.class);
        assertEquals(transform, new HotineObliqueMercator(params));
        descriptor = ((MapProjection) transform).getParameterDescriptors();
        assertFalse(AbstractIdentifiedObject.nameMatches(descriptor, "Oblique Mercator"));
        assertTrue(AbstractIdentifiedObject.nameMatches(descriptor, "Hotine Oblique Mercator"));
        assertNotEquals(transform, standard);
    }

    /**
     * Oblique Mercator with azimuth 90° (Swiss LV03/LV95). The central meridian constant must not lose precision when
     * asin is evaluated next to 1, and points on the central meridian must project like their neighbours. Expected
     * values computed with PROJ "+proj=somerc +ellps=bessel". South of the oblique pole (about -43°) PROJ "omerc" is
     * wrong exactly on the central meridian, so that point expects the mean of "omerc" at 1E-5° on either side.
     */
    @Test
    public void testObliqueMercatorAzimuth90() throws FactoryException, TransformException {
        ParameterValueGroup params = mtFactory.getDefaultParameters("Oblique Mercator");
        setObliqueMercatorParameter(params);
        MathTransform transform = mtFactory.createParameterizedTransform(params);

        doTransform(
                new Position2D(7.439583333333333, 46.952405555555565), new Position2D(600000.0, 200000.0), transform);
        doTransform(new Position2D(7.61787, 47.50416), new Position2D(613430.6704, 261350.8027), transform);
        doTransform(new Position2D(9.37378, 47.42510), new Position2D(745908.9548, 254346.1447), transform);
        doTransform(new Position2D(6.14295, 46.20601), new Position2D(499940.2048, 117863.1102), transform);
        doTransform(new Position2D(7.439583333333333, 47.5), new Position2D(600000.0, 260873.0507), transform);
        doTransform(new Position2D(7.439583333333333, -60), new Position2D(-19439641.1815, -12047506.4659), transform);
    }

    /**
     * Oblique Mercator with azimuth -90°: the same projection as azimuth 90° with the opposite rectified grid angle, so
     * the projection centre must still land on the false origin. Expected values computed with PROJ "+proj=omerc
     * +ellps=bessel +alpha=-90 +gamma=-90".
     */
    @Test
    public void testObliqueMercatorAzimuthMinus90() throws FactoryException, TransformException {
        ParameterValueGroup params = mtFactory.getDefaultParameters("Oblique Mercator");
        setObliqueMercatorParameter(params);
        params.parameter("azimuth").setValue(-90.0);
        params.parameter("rectified_grid_angle").setValue(-90.0);
        MathTransform transform = mtFactory.createParameterizedTransform(params);

        doTransform(
                new Position2D(7.439583333333333, 46.952405555555565), new Position2D(600000.0, 200000.0), transform);
        doTransform(new Position2D(7.61787, 47.50416), new Position2D(613430.6704, 261350.8027), transform);
        doTransform(new Position2D(9.37378, 47.42510), new Position2D(745908.9548, 254346.1447), transform);
    }

    /**
     * Hotine Oblique Mercator with azimuth 90° and the centre on the equator, where the constant that is 1 elsewhere is
     * 0 and must stay 0. Expected values computed with PROJ "+proj=omerc +ellps=WGS84 +alpha=90 +gamma=90 +no_uoff".
     */
    @Test
    public void testHotineObliqueMercatorAzimuth90OnEquator() throws FactoryException, TransformException {
        ParameterValueGroup params = mtFactory.getDefaultParameters("Hotine_Oblique_Mercator");
        params.parameter("semi_major").setValue(6378137.0);
        params.parameter("semi_minor").setValue(6356752.314245179);
        params.parameter("longitude_of_center").setValue(7.439583333333333);
        params.parameter("latitude_of_center").setValue(0.0);
        params.parameter("azimuth").setValue(90.0);
        params.parameter("rectified_grid_angle").setValue(90.0);
        params.parameter("scale_factor").setValue(1.0);
        params.parameter("false_easting").setValue(600000.0);
        params.parameter("false_northing").setValue(200000.0);
        MathTransform transform = mtFactory.createParameterizedTransform(params);

        doTransform(new Position2D(7.439583333333333, 0), new Position2D(600000.0, 200000.0), transform);
        doTransform(new Position2D(8.7395, 1), new Position2D(744706.0614, 310579.9652), transform);
    }

    /**
     * Oblique Mercator with an azimuth close to, but not exactly, 90°: the azimuth 90° handling must not apply.
     * Expected values computed with PROJ "+proj=omerc +ellps=bessel +alpha=89.99 +gamma=90".
     */
    @Test
    public void testObliqueMercatorAzimuthNear90() throws FactoryException, TransformException {
        ParameterValueGroup params = mtFactory.getDefaultParameters("Oblique Mercator");
        setObliqueMercatorParameter(params);
        params.parameter("azimuth").setValue(89.99);
        MathTransform transform = mtFactory.createParameterizedTransform(params);

        doTransform(
                new Position2D(7.439583333333333, 46.952405555555565), new Position2D(600000.0, 200000.0), transform);
        doTransform(new Position2D(8, 47.5), new Position2D(642230.8785, 261016.5809), transform);
    }

    /** For {@link #testObliqueMercator} internal use only. */
    private static void setObliqueMercatorParameter(ParameterValueGroup params) {
        params.parameter("semi_major").setValue(6377397.155);
        params.parameter("semi_minor").setValue(6356078.963);
        params.parameter("longitude_of_center").setValue(7.439583333333333);
        params.parameter("latitude_of_center").setValue(46.952405555555565);
        params.parameter("azimuth").setValue(90.0);
        params.parameter("scale_factor").setValue(1.0);
        params.parameter("false_easting").setValue(600000.0);
        params.parameter("false_northing").setValue(200000.0);
        params.parameter("rectified_grid_angle").setValue(90.0);
    }

    /** Some tests for the Lambert Conic Conformal Projection. */
    @Test
    public void testLambert() throws FactoryException, TransformException {

        ///////////////////////////////////////
        // Lambert_Conformal_Conic_1SP tests //
        ///////////////////////////////////////
        if (VERBOSE) {
            printParameters("Lambert_Conformal_Conic_1SP");
        }

        // EPGS p. 18
        ParameterValueGroup params = mtFactory.getDefaultParameters("Lambert_Conformal_Conic_1SP");
        params.parameter("semi_major").setValue(6378206.4);
        params.parameter("semi_minor").setValue(6356583.8);
        params.parameter("central_meridian").setValue(-77.0);
        params.parameter("latitude_of_origin").setValue(18.0);
        params.parameter("scale_factor").setValue(1.0);
        params.parameter("false_easting").setValue(250000.0);
        params.parameter("false_northing").setValue(150000.0);
        MathTransform transform = mtFactory.createParameterizedTransform(params);
        doTransform(new Position2D(-76.943683333, 17.932166666), new Position2D(255966.58, 142493.51), transform);

        // Spherical (me)
        params.parameter("semi_major").setValue(6370997.0);
        params.parameter("semi_minor").setValue(6370997.0);
        params.parameter("central_meridian").setValue(111.0);
        params.parameter("latitude_of_origin").setValue(-55.0);
        params.parameter("scale_factor").setValue(1.0);
        params.parameter("false_easting").setValue(500000.0);
        params.parameter("false_northing").setValue(1000000.0);
        transform = mtFactory.createParameterizedTransform(params);
        doTransform(
                new Position2D(151.283333333, -33.916666666), new Position2D(4232963.1816, 2287639.9866), transform);

        ///////////////////////////////////////
        // Lambert_Conformal_Conic_2SP tests //
        ///////////////////////////////////////
        if (VERBOSE) {
            printParameters("Lambert_Conformal_Conic_2SP");
        }
        // EPSG p. 17
        params = mtFactory.getDefaultParameters("Lambert_Conformal_Conic_2SP");
        params.parameter("semi_major").setValue(6378206.4);
        params.parameter("semi_minor").setValue(6356583.8);
        params.parameter("central_meridian").setValue(-99.0);
        params.parameter("latitude_of_origin").setValue(27.833333333);
        params.parameter("standard_parallel_1").setValue(28.383333333);
        params.parameter("standard_parallel_2").setValue(30.283333333);
        params.parameter("false_easting").setValue(609601.218); // metres
        params.parameter("false_northing").setValue(0.0);
        transform = mtFactory.createParameterizedTransform(params);
        doTransform(new Position2D(-96.0, 28.5), new Position2D(903277.7965, 77650.94219), transform);

        // Spherical (me)
        params.parameter("semi_major").setValue(6370997.0);
        params.parameter("semi_minor").setValue(6370997.0);
        params.parameter("central_meridian").setValue(-120.0);
        params.parameter("latitude_of_origin").setValue(0.0);
        params.parameter("standard_parallel_1").setValue(2.0);
        params.parameter("standard_parallel_2").setValue(60.0);
        params.parameter("false_easting").setValue(0.0);
        params.parameter("false_northing").setValue(0.0);
        transform = mtFactory.createParameterizedTransform(params);
        doTransform(
                new Position2D(139.733333333, 35.6833333333), new Position2D(-6789805.6471, 7107623.6859), transform);

        // 1SP where SP != lat of origin (me)
        params.parameter("semi_major").setValue(6378137.0);
        params.parameter("semi_minor").setValue(6356752.31424518);
        params.parameter("central_meridian").setValue(0.0);
        params.parameter("latitude_of_origin").setValue(-50.0);
        params.parameter("standard_parallel_1").setValue(-40.0);
        params.parameter("standard_parallel_2").setValue(-40.0);
        params.parameter("false_easting").setValue(100000.0);
        params.parameter("false_northing").setValue(0.0);
        transform = mtFactory.createParameterizedTransform(params);
        doTransform(new Position2D(18.45, -33.9166666666), new Position2D(1803288.3324, 1616657.7846), transform);

        ///////////////////////////////////////////////
        // Lambert_Conformal_Conic_2SP_Belgium test  //
        ///////////////////////////////////////////////
        if (VERBOSE) {
            printParameters("Lambert_Conformal_Conic_2SP_Belgium");
        }
        // epsg p. 19
        params = mtFactory.getDefaultParameters("Lambert_Conformal_Conic_2SP_Belgium");
        params.parameter("semi_major").setValue(6378388.0);
        params.parameter("semi_minor").setValue(6356911.946);
        params.parameter("central_meridian").setValue(4.356939722);
        params.parameter("latitude_of_origin").setValue(90.0);
        params.parameter("standard_parallel_1").setValue(49.833333333);
        params.parameter("standard_parallel_2").setValue(51.166666666);
        params.parameter("false_easting").setValue(150000.01);
        params.parameter("false_northing").setValue(5400088.44);
        transform = mtFactory.createParameterizedTransform(params);
        doTransform(new Position2D(5.807370277, 50.6795725), new Position2D(251763.20, 153034.13), transform);
    }

    /** Some tests for Krovak Projection. */
    @Test
    public void testKrovak() throws FactoryException, TransformException {

        ///////////////////////////////////////
        //          Krovak tests             //
        ///////////////////////////////////////
        if (VERBOSE) {
            printParameters("Krovak");
        }

        ParameterValueGroup params = mtFactory.getDefaultParameters("Krovak");
        params.parameter("semi_major").setValue(6377397.155);
        params.parameter("semi_minor").setValue(6356078.963);
        params.parameter("latitude_of_center").setValue(49.5);
        params.parameter("longitude_of_center").setValue(42.5 - 17.66666666666667);
        params.parameter("azimuth").setValue(30.28813972222222);
        params.parameter("pseudo_standard_parallel_1").setValue(78.5);
        params.parameter("scale_factor").setValue(0.9999);
        MathTransform transform = mtFactory.createParameterizedTransform(params);
        doTransform(new Position2D(14.370530947, 50.071153856), new Position2D(-746742.6075, -1044389.4516), transform);
    }

    /** Some tests for Stereographic projection. */
    @Test
    public void testStereographic() throws FactoryException, TransformException {

        ///////////////////////////////////////
        //     Polar_Stereographic tests     //
        ///////////////////////////////////////
        if (VERBOSE) {
            printParameters("Polar_Stereographic");
        }

        //
        // http://www.remotesensing.org/geotiff/proj_list/polar_stereographic.html
        //
        ParameterValueGroup params = mtFactory.getDefaultParameters("Stereographic_North_Pole");
        params.parameter("semi_major").setValue(6378137.0);
        params.parameter("semi_minor").setValue(6356752.31424518);
        params.parameter("standard_parallel_1").setValue(71.0);
        params.parameter("central_meridian").setValue(-96.0);
        params.parameter("scale_factor").setValue(1.0);
        params.parameter("false_easting").setValue(0);
        params.parameter("false_northing").setValue(0);
        MathTransform transform = mtFactory.createParameterizedTransform(params);
        doTransform(
                new Position2D(-121.33955, 39.1012523), // 121°20'22.38"W 39°6'4.508"N
                new Position2D(-2529570, -5341800),
                transform);

        //
        // http://jira.codehaus.org/browse/GEOS-1037
        //
        params = mtFactory.getDefaultParameters("Polar_Stereographic");
        params.parameter("semi_major").setValue(6378137.0);
        params.parameter("semi_minor").setValue(6356752.31424518);
        params.parameter("latitude_of_origin").setValue(-90);
        params.parameter("central_meridian").setValue(0);
        params.parameter("scale_factor").setValue(0.97276901289);
        params.parameter("false_easting").setValue(0);
        params.parameter("false_northing").setValue(0);
        transform = mtFactory.createParameterizedTransform(params);
        final double[] tolerance = {0.1, 0.1};
        doTransform(new Position2D(10, -85), new Position2D(94393.99, 535334.89), transform);
        doTransform(new Position2D(-75, -80), new Position2D(-1052066.625, 281900.375), transform, tolerance);
        doTransform(new Position2D(-75, -70), new Position2D(-2119718.750, 567976.875), transform, tolerance);
        doTransform(new Position2D(-75, -60), new Position2D(-3219560.250, 862678.563), transform, tolerance);
    }
}
