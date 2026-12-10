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
package org.geotools.data.jdbc.ds;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.lang.reflect.Field;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.apache.commons.dbcp.BasicDataSource;
import org.geotools.data.jdbc.datasource.LeakFreeStartBasicDataSource;
import org.h2.api.ErrorCode;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class LeakFreeStartBasicDataSourceTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    /** A database that cannot be opened fails the request and leaves no idle connection evictor scheduled. */
    @Test
    public void testFailedOpen() throws Exception {
        int evictorsBefore = scheduledEvictors();
        BasicDataSource ds = openIfExists(new File(tmp.getRoot(), "missing"));
        try {
            SQLException e = assertThrows(SQLException.class, ds::getConnection);
            SQLException cause = (SQLException) e.getCause();
            assertEquals(ErrorCode.DATABASE_NOT_FOUND_WITH_IF_EXISTS_1, cause.getErrorCode());
            assertEquals(evictorsBefore, scheduledEvictors());
        } finally {
            ds.close();
        }
    }

    /** After a failed open, the pool starts once the database can be opened. */
    @Test
    public void testStartAfterFailedOpen() throws Exception {
        int evictorsBefore = scheduledEvictors();
        File database = new File(tmp.getRoot(), "late");
        BasicDataSource ds = openIfExists(database);
        try {
            assertThrows(SQLException.class, ds::getConnection);
            // the database appears, for example when a network share comes back
            DriverManager.getConnection("jdbc:h2:" + database.getAbsolutePath()).close();

            try (Connection cx = ds.getConnection()) {
                assertTrue(cx.isValid(1));
            }
            assertEquals(evictorsBefore + 1, scheduledEvictors());
        } finally {
            ds.close();
        }
        assertEquals(evictorsBefore, scheduledEvictors());
    }

    /** Creates a data source with an idle connection evictor, for an H2 database that must already exist. */
    private static BasicDataSource openIfExists(File database) {
        BasicDataSource ds = new LeakFreeStartBasicDataSource();
        ds.setDriverClassName("org.h2.Driver");
        ds.setUrl("jdbc:h2:" + database.getAbsolutePath() + ";IFEXISTS=TRUE");
        ds.setTimeBetweenEvictionRunsMillis(30_000);
        return ds;
    }

    /** Counts the pools that commons-pool runs an idle object evictor for, across the whole JVM. */
    public static int scheduledEvictors() throws ReflectiveOperationException {
        Class<?> evictionTimer = Class.forName("org.apache.commons.pool.impl.EvictionTimer");
        Field usageCount = evictionTimer.getDeclaredField("_usageCount");
        usageCount.setAccessible(true);
        return usageCount.getInt(null);
    }
}
