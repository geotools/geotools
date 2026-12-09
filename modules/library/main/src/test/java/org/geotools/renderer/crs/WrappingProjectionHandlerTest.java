/*
 *    GeoTools - The Open Source Java GIS Toolkit
 *    http://geotools.org
 *
 *    (C) 2020, Open Source Geospatial Foundation (OSGeo)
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
package org.geotools.renderer.crs;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.api.referencing.operation.MathTransform;
import org.geotools.geometry.jts.JTS;
import org.geotools.geometry.jts.ReferencedEnvelope;
import org.geotools.referencing.CRS;
import org.geotools.referencing.crs.DefaultGeographicCRS;
import org.geotools.referencing.cs.DefaultCoordinateSystemAxis;
import org.geotools.referencing.cs.DefaultEllipsoidalCS;
import org.geotools.referencing.datum.DefaultGeodeticDatum;
import org.geotools.referencing.operation.transform.IdentityTransform;
import org.junit.Test;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryCollection;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.io.WKTReader;

public class WrappingProjectionHandlerTest {

    /** A 2 x 2 degrees square, longitude first */
    static final Envelope DATA_LON_LAT = new Envelope(10, 12, 44, 46);

    static final MathTransform IDENTITY = IdentityTransform.create(2);

    static final long TIMEOUT_MILLIS = 30000;

    final GeometryFactory gf = new GeometryFactory();
    final WKTReader wktReader = new WKTReader();

    /**
     * Tests the accumulate function using a Geometry collection with different geometry types, checking that it should
     * returns a {@link Geometry} class.
     */
    @Test
    public void testAccumulateWithDifferentGeometryTypes() throws Exception {
        List<Geometry> resultGeoms = new ArrayList<>();
        Geometry point = wktReader.read("POINT(1 1)");
        Geometry line = wktReader.read("LINESTRING(1 1, 1 2, 2 2)");
        GeometryCollection collection = new GeometryCollection(new Geometry[] {point, line}, gf);
        ReferencedEnvelope envelope = new ReferencedEnvelope(0, 5, 0, 5, CRS.decode("EPSG:4326"));
        Class resultClass = WrappingProjectionHandler.accumulate(resultGeoms, collection, null, envelope);
        assertEquals(Geometry.class, resultClass);
    }

    /**
     * Tests the handling of a pre-flipped geometry, checking that the geometry is wrapped correctly
     *
     * @throws Exception in case of error
     */
    @Test
    public void testPreFlipped() throws Exception {
        CoordinateReferenceSystem WGS84 = DefaultGeographicCRS.WGS84;
        ReferencedEnvelope world = new ReferencedEnvelope(-180, 180, -40, 40, WGS84);
        CoordinateReferenceSystem MERCATOR = CRS.decode("EPSG:3395", true);
        ReferencedEnvelope mercatorEnvelope = world.transform(MERCATOR, true);
        mercatorEnvelope.translate(mercatorEnvelope.getWidth() / 2, 0);
        Geometry polygon = wktReader.read(
                "MultiPolygon (((179.62477969 52.46819975, 179.51039918 52.20137203, 179.94028987 52.14290407, -179.9428079 52.40938205, 179.62477969 52.46819975)))");
        Map<String, Object> params = new HashMap<>();
        params.put(WrappingProjectionHandler.DATELINE_WRAPPING_CHECK_ENABLED, true);

        MathTransform mt = CRS.findMathTransform(WGS84, MERCATOR, true);
        Geometry reprojected = JTS.transform(polygon, mt);

        ProjectionHandler handler = ProjectionHandlerFinder.getHandler(mercatorEnvelope, WGS84, true, params);
        Geometry preProcessed = handler.preProcess(polygon);
        assertEquals(WrappingProjectionHandler.PREFLIPPED_OBJECT, preProcessed.getUserData());
        reprojected.setUserData(WrappingProjectionHandler.PREFLIPPED_OBJECT);
        Geometry postGeom = handler.postProcess(mt, reprojected);
        Envelope env = postGeom.getEnvelopeInternal();
        double EPS = 1e-5;
        // check the geometry is in the same area as the rendering envelope
        assertEquals(0.0, env.getMinX(), EPS);
        assertEquals(-1.0, env.getMaxX(), EPS);
    }

    private Geometry postProcess(ReferencedEnvelope renderingEnvelope, Envelope data) throws Exception {
        CoordinateReferenceSystem crs = renderingEnvelope.getCoordinateReferenceSystem();
        ProjectionHandler handler = ProjectionHandlerFinder.getHandler(renderingEnvelope, crs, true);
        return handler.postProcess(IDENTITY, JTS.toGeometry(data, gf));
    }

    private static double[] minOrdinates(Geometry geometry, int dimension) {
        double[] mins = new double[geometry.getNumGeometries()];
        for (int i = 0; i < mins.length; i++) {
            Envelope e = geometry.getGeometryN(i).getEnvelopeInternal();
            mins[i] = new ReferencedEnvelope(e, null).getMinimum(dimension);
        }
        return mins;
    }

    /**
     * Checks the minimum ordinates in {@code mins}: the original geometry at {@code original}, then {@code copies}
     * copies one period apart, the first one at {@code firstCopy}.
     */
    private static void assertOriginalAndCopies(int copies, double original, double firstCopy, double[] mins) {
        assertEquals(copies + 1, mins.length);
        assertEquals(original, mins[0], 0);
        for (int i = 1; i < mins.length; i++) {
            assertEquals(firstCopy + (i - 1) * 360, mins[i], 0);
        }
    }

    /**
     * A CRS:84 request with a BBOX in metres is centred one million degrees east of the data. The copies fill the wrap
     * window around the request centre.
     */
    @Test
    public void testRequestFarEast() throws Exception {
        ReferencedEnvelope request = new ReferencedEnvelope(-9e6, 11e6, -90, 90, DefaultGeographicCRS.WGS84);

        Geometry result = postProcess(request, DATA_LON_LAT);

        assertOriginalAndCopies(21, 10, 996130, minOrdinates(result, 0));
    }

    @Test
    public void testRequestFarWest() throws Exception {
        ReferencedEnvelope request = new ReferencedEnvelope(-11e6, 9e6, -90, 90, DefaultGeographicCRS.WGS84);

        Geometry result = postProcess(request, DATA_LON_LAT);

        assertOriginalAndCopies(21, 10, -1003670, minOrdinates(result, 0));
    }

    @Test
    public void testRequestFarEastLatitudeFirst() throws Exception {
        // built explicitly, so that axis order hints set by other tests cannot make it longitude first
        CoordinateReferenceSystem latLon = new DefaultGeographicCRS(
                "WGS 84 latitude first",
                DefaultGeodeticDatum.WGS84,
                new DefaultEllipsoidalCS(
                        "latitude, longitude",
                        DefaultCoordinateSystemAxis.GEODETIC_LATITUDE,
                        DefaultCoordinateSystemAxis.GEODETIC_LONGITUDE));
        ReferencedEnvelope request = new ReferencedEnvelope(-90, 90, -9e6, 11e6, latLon);
        Envelope dataLatLon = new Envelope(
                DATA_LON_LAT.getMinY(), DATA_LON_LAT.getMaxY(), DATA_LON_LAT.getMinX(), DATA_LON_LAT.getMaxX());

        Geometry result = postProcess(request, dataLatLon);

        assertOriginalAndCopies(21, 10, 996130, minOrdinates(result, 1));
    }

    /** At 1e20 degrees adding a period does not change a double, so no copies are made. */
    @Test(timeout = TIMEOUT_MILLIS)
    public void testRequestBeyondDoublePrecision() throws Exception {
        ReferencedEnvelope request =
                new ReferencedEnvelope(1e20 - 1e6, 1e20 + 1e6, -90, 90, DefaultGeographicCRS.WGS84);

        Geometry result = postProcess(request, DATA_LON_LAT);

        assertTrue(result.isEmpty());
    }

    @Test(timeout = TIMEOUT_MILLIS)
    public void testNonFiniteEnvelope() throws Exception {
        ReferencedEnvelope request =
                new ReferencedEnvelope(Double.NEGATIVE_INFINITY, 1e10, -90, 90, DefaultGeographicCRS.WGS84);

        Geometry result = postProcess(request, DATA_LON_LAT);

        assertEquals(JTS.toGeometry(DATA_LON_LAT, gf), result);
    }

    @Test
    public void testWorldThreeTimes() throws Exception {
        ReferencedEnvelope request = new ReferencedEnvelope(-540, 540, -90, 90, DefaultGeographicCRS.WGS84);

        Geometry result = postProcess(request, DATA_LON_LAT);

        assertEquals(3, result.getNumGeometries());
        assertEquals(-350, result.getEnvelopeInternal().getMinX(), 0);
        assertEquals(372, result.getEnvelopeInternal().getMaxX(), 0);
    }

    /** A very wide request centred on the data gets copies up to the wrap limit on both sides. */
    @Test
    public void testWideRequest() throws Exception {
        ReferencedEnvelope request = new ReferencedEnvelope(-1e7 + 11, 1e7 + 11, -90, 90, DefaultGeographicCRS.WGS84);

        Geometry result = postProcess(request, DATA_LON_LAT);

        assertEquals(21, result.getNumGeometries());
        assertEquals(-3590, result.getEnvelopeInternal().getMinX(), 0);
        assertEquals(3612, result.getEnvelopeInternal().getMaxX(), 0);
    }

    /** Data just east of the dateline and a request centred on the Pacific: the data is drawn once, one period east. */
    @Test
    public void testDatelineCrossing() throws Exception {
        Envelope data = new Envelope(-179, -175, -10, 10);
        ReferencedEnvelope request = new ReferencedEnvelope(170, 370, -60, 60, DefaultGeographicCRS.WGS84);

        Geometry result = postProcess(request, data);

        assertEquals(1, result.getNumGeometries());
        assertEquals(181, result.getEnvelopeInternal().getMinX(), 0);
        assertEquals(185, result.getEnvelopeInternal().getMaxX(), 0);
    }

    @Test
    public void testNoCopies() throws Exception {
        ReferencedEnvelope request = new ReferencedEnvelope(-25, 45, 34, 72, DefaultGeographicCRS.WGS84);

        Geometry result = postProcess(request, DATA_LON_LAT);

        assertEquals(JTS.toGeometry(DATA_LON_LAT, gf), result);
    }
}
