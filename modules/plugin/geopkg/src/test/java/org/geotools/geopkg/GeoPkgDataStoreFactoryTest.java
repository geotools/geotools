/*
 *    GeoTools - The Open Source Java GIS Toolkit
 *    http://geotools.org
 *
 *    (C) 2002-2010, Open Source Geospatial Foundation (OSGeo)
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

import static org.geotools.data.jdbc.ds.LeakFreeStartBasicDataSourceTest.scheduledEvictors;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.Serializable;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.geotools.api.data.DataStore;
import org.geotools.feature.simple.SimpleFeatureTypeBuilder;
import org.geotools.jdbc.JDBCDataStore;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.locationtech.jts.geom.Point;
import org.sqlite.SQLiteConnection;
import org.sqlite.SQLiteErrorCode;
import org.sqlite.SQLiteException;

public class GeoPkgDataStoreFactoryTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder(new File("target"));

    private static final String dbName = "test.gpkg";
    private static final String dbName2 = "test2.gpkg";

    @Test
    public void testBaseDirectory() throws IOException {
        createGeoPackage(dbName, null, "noo");
        assertTrue(new File(tmp.getRoot(), dbName).exists());
    }

    @Test
    public void testConnectTimeout() throws Exception {
        AtomicBoolean failed = new AtomicBoolean(false);
        AtomicLong time = new AtomicLong(0);
        CountDownLatch latch = new CountDownLatch(1);
        Thread thread1 = new Thread(() -> {
            try {
                createGeoPackage(dbName2, null, "foo");
                Connection connection = DriverManager.getConnection("jdbc:sqlite:file:"
                        + tmp.getRoot().toPath().resolve(dbName2).toAbsolutePath());
                Statement statement = connection.createStatement();
                statement.executeUpdate("PRAGMA locking_mode = EXCLUSIVE");
                PreparedStatement preparedStatement = connection.prepareStatement("INSERT INTO foo (name) VALUES (?)");
                for (int i = 0; i < 100; i++) {
                    preparedStatement.setString(1, String.valueOf(i));
                    preparedStatement.executeUpdate();
                }
            } catch (SQLException | IOException e) {
                failed.set(true);
            } finally {
                // Release the latch to allow Thread 2 to proceed
                latch.countDown();
            }
        });

        Thread thread2 = new Thread(() -> {
            long start = System.currentTimeMillis();
            try {
                // Wait for Thread 1 to acquire the lock and start the transaction
                latch.await();
                // set the timeout to 1 ms in order to trigger the timeout exception
                // as soon as possible
                createGeoPackage(dbName2, 1, "moo");
                // Thread 2: Test should have timed out due to busy database.
                failed.set(true);
            } catch (InterruptedException | IOException e) {
                failed.set(true);
            } catch (RuntimeException re) {
                // this is expected because the database is locked
                long end = System.currentTimeMillis();
                time.set(end - start);
            }
        });

        thread1.start();
        thread2.start();
        // Wait for both threads to finish
        thread1.join();
        thread2.join();
        assertFalse(failed.get());
        assertTrue(time.get() <= 10000);
    }

    @Test
    public void testImmutableUrlParameter() throws IOException {
        GeoPkgDataStoreFactory factory = new GeoPkgDataStoreFactory();
        Map<String, Serializable> map = new HashMap<>();
        map.put(GeoPkgDataStoreFactory.DBTYPE.key, "geopkg");
        map.put(GeoPkgDataStoreFactory.DATABASE.key, tmp.newFile("immutable.gpkg"));
        map.put(GeoPkgDataStoreFactory.IMMUTABLE.key, true);

        assertTrue(factory.createDataSource(map).getUrl().endsWith("?immutable=true"));
    }

    @Test
    public void testImmutableParameterInfo() {
        assertTrue(Arrays.asList(new GeoPkgDataStoreFactory().getParametersInfo())
                .contains(GeoPkgDataStoreFactory.IMMUTABLE));
    }

    /** The store hands a returned connection out again, so it opens the file once for many requests. */
    @Test
    @SuppressWarnings("PMD.CloseResource") // the store pool owns the connection
    public void testConnectionReused() throws Exception {
        JDBCDataStore store = openGeoPackage();
        try {
            SQLiteConnection first = borrowAndReturn(store);
            SQLiteConnection second = borrowAndReturn(store);
            assertSame(first, second);
        } finally {
            store.dispose();
        }
    }

    /** An idle pooled connection stays open until the store is disposed. */
    @Test
    @SuppressWarnings("PMD.CloseResource") // the store pool owns the connection
    public void testDispose() throws Exception {
        JDBCDataStore store = openGeoPackage();
        SQLiteConnection pooled;
        try {
            pooled = borrowAndReturn(store);
            assertFalse(pooled.isClosed());
        } finally {
            store.dispose();
        }
        assertTrue(pooled.isClosed());
    }

    /** The store schedules an idle connection evictor once it opens a connection, and stops it on dispose. */
    @Test
    public void testIdleEvictor() throws Exception {
        int evictorsBefore = scheduledEvictors();
        JDBCDataStore store = openGeoPackage();
        try {
            borrowAndReturn(store);
            assertEquals(evictorsBefore + 1, scheduledEvictors());
        } finally {
            store.dispose();
        }
        assertEquals(evictorsBefore, scheduledEvictors());
    }

    /** A file that cannot be opened fails the request and leaves no idle connection evictor scheduled. */
    @Test
    public void testFailedOpen() throws Exception {
        int evictorsBefore = scheduledEvictors();
        JDBCDataStore store = openStore(new File(tmp.getRoot(), "missing/test.gpkg"));
        try {
            SQLException e = assertThrows(SQLException.class, () -> borrowAndReturn(store));
            SQLiteException cause = (SQLiteException) e.getCause();
            assertEquals(SQLiteErrorCode.SQLITE_CANTOPEN, cause.getResultCode());
            assertEquals(evictorsBefore, scheduledEvictors());
        } finally {
            store.dispose();
        }
    }

    private JDBCDataStore openGeoPackage() throws IOException {
        createGeoPackage(dbName, null, "foo");
        return openStore(new File(tmp.getRoot(), dbName));
    }

    private static JDBCDataStore openStore(File database) throws IOException {
        Map<String, Serializable> map = new HashMap<>();
        map.put(GeoPkgDataStoreFactory.DBTYPE.key, "geopkg");
        map.put(GeoPkgDataStoreFactory.DATABASE.key, database);
        return new GeoPkgDataStoreFactory().createDataStore(map);
    }

    private static SQLiteConnection borrowAndReturn(JDBCDataStore store) throws SQLException {
        try (Connection cx = store.getDataSource().getConnection()) {
            return cx.unwrap(SQLiteConnection.class);
        }
    }

    private void createGeoPackage(String geoPackageName, Integer connectTimeout, String tableName) throws IOException {
        Map<String, Serializable> map = new HashMap<>();
        map.put(GeoPkgDataStoreFactory.DBTYPE.key, "geopkg");
        map.put(GeoPkgDataStoreFactory.DATABASE.key, geoPackageName);
        if (connectTimeout != null) {
            GeoPkgDataStoreFactory.setSqlLiteConnectTimeout(connectTimeout);
        }
        GeoPkgDataStoreFactory factory = new GeoPkgDataStoreFactory();
        factory.setBaseDirectory(tmp.getRoot());

        // create some data to trigger file creation
        SimpleFeatureTypeBuilder b = new SimpleFeatureTypeBuilder();
        b.setName(tableName);
        b.setNamespaceURI("http://geotools.org");
        b.setSRS("EPSG:4326");
        b.add("geom", Point.class);
        b.add("name", String.class);

        DataStore data = factory.createDataStore(map);
        data.createSchema(b.buildFeatureType());
        data.dispose();
    }
}
