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
package org.geotools.geopkg;

import static org.geotools.geopkg.GeoPackage.GPKG_110_APPID;
import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import java.io.File;
import java.io.IOException;
import java.io.Serializable;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.HashMap;
import java.util.Map;
import org.apache.commons.dbcp.BasicDataSource;
import org.geotools.api.data.DataStore;
import org.geotools.api.data.SimpleFeatureStore;
import org.geotools.api.feature.simple.SimpleFeatureType;
import org.geotools.data.DataUtilities;
import org.geotools.data.jdbc.datasource.DBCPDataSource;
import org.geotools.feature.simple.SimpleFeatureBuilder;
import org.geotools.jdbc.JDBCDataStore;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.sqlite.SQLiteErrorCode;

/** Opens GeoPackages written by other tools, with an application id GeoTools does not write. */
public class GeoPkgApplicationIdTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder(new File("target"));

    @Test
    public void testReadOnlyGeoPackage11() throws Exception {
        File file = createGeoPackage(GPKG_110_APPID);
        JDBCDataStore store = openReadOnly(file);
        try {
            assertEquals(1, store.getFeatureSource("areas").getCount(null));
        } finally {
            store.dispose();
        }
    }

    /** A writable GeoPackage 1.1 keeps its application id: GeoTools does not upgrade it. */
    @Test
    public void testWritableGeoPackage11() throws Exception {
        File file = createGeoPackage(GPKG_110_APPID);
        DataStore store = new GeoPkgDataStoreFactory().createDataStore(params(file));
        try {
            assertEquals(1, store.getFeatureSource("areas").getCount(null));
        } finally {
            store.dispose();
        }

        assertEquals(GPKG_110_APPID, applicationId(file));
    }

    @Test
    public void testReadOnlyUnknownApplicationId() throws Exception {
        File file = createGeoPackage(0);
        JDBCDataStore store = openReadOnly(file);
        try {
            assertEquals(1, store.getFeatureSource("areas").getCount(null));
        } finally {
            store.dispose();
        }
    }

    /** A file missing a table the reader needs fails, and each failed connection goes back to the pool. */
    @Test
    public void testFailedInitialization() throws Exception {
        File file = createGeoPackage(0);
        execute(file, "DROP TABLE gpkg_extensions");
        JDBCDataStore store = openReadOnly(file);
        try {
            for (int i = 0; i < 3; i++) {
                RuntimeException e = assertThrows(RuntimeException.class, store::getTypeNames);
                assertThat(e.getCause().getMessage(), containsString(SQLiteErrorCode.SQLITE_READONLY.name()));
            }

            BasicDataSource pool = (BasicDataSource) ((DBCPDataSource) store.getDataSource()).getWrapped();
            assertEquals(0, pool.getNumActive());
            assertEquals(1, pool.getNumIdle());
        } finally {
            store.dispose();
        }
    }

    /** Creates a GeoPackage with one feature, then sets its application id and drops the optional metadata tables. */
    private File createGeoPackage(int applicationId) throws Exception {
        File file = new File(tmp.getRoot(), "legacy_" + Integer.toHexString(applicationId) + ".gpkg");
        DataStore store = new GeoPkgDataStoreFactory().createDataStore(params(file));
        try {
            SimpleFeatureType type = DataUtilities.createType("areas", "the_geom:Point:srid=4326,name:String");
            store.createSchema(type);
            SimpleFeatureBuilder builder = new SimpleFeatureBuilder(type);
            builder.add(new GeometryFactory().createPoint(new Coordinate(10, 45)));
            builder.add("a");
            SimpleFeatureStore features = (SimpleFeatureStore) store.getFeatureSource("areas");
            features.addFeatures(DataUtilities.collection(builder.buildFeature(null)));
        } finally {
            store.dispose();
        }

        execute(file, "PRAGMA application_id = " + applicationId);
        execute(file, "DROP TABLE gpkg_metadata_reference");
        execute(file, "DROP TABLE gpkg_metadata");
        return file;
    }

    private static void execute(File file, String sql) throws Exception {
        try (Connection cx = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
                Statement st = cx.createStatement()) {
            st.execute(sql);
        }
    }

    private static int applicationId(File file) throws Exception {
        try (Connection cx = DriverManager.getConnection("jdbc:sqlite:" + file.getAbsolutePath());
                Statement st = cx.createStatement();
                ResultSet rs = st.executeQuery("PRAGMA application_id")) {
            // PRAGMA application_id always returns one row, 0 when the id is not set
            return rs.next() ? rs.getInt(1) : 0;
        }
    }

    private static JDBCDataStore openReadOnly(File file) throws IOException {
        Map<String, Serializable> params = params(file);
        params.put(GeoPkgDataStoreFactory.READ_ONLY.key, true);
        return new GeoPkgDataStoreFactory().createDataStore(params);
    }

    private static Map<String, Serializable> params(File file) {
        Map<String, Serializable> params = new HashMap<>();
        params.put(GeoPkgDataStoreFactory.DBTYPE.key, "geopkg");
        params.put(GeoPkgDataStoreFactory.DATABASE.key, file);
        return params;
    }
}
