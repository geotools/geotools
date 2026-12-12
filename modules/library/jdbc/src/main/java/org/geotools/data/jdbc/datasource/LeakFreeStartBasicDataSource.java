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
package org.geotools.data.jdbc.datasource;

import java.sql.SQLException;
import javax.sql.DataSource;
import org.apache.commons.dbcp.BasicDataSource;

/**
 * A DBCP {@link BasicDataSource} that does not leak a pool when the database cannot be opened.
 *
 * <p>DBCP 1.4 starts the pool on first use: each {@link #getConnection()} call runs {@link #createDataSource()} until
 * one call succeeds, and later calls reuse that pool. Each attempt creates a pool and schedules its idle connection
 * evictor before it opens the first connection. When that open fails, DBCP keeps the pool, and the next attempt
 * replaces it without closing it. This class closes the pool of a failed attempt. Once the pool has started, it behaves
 * like {@link BasicDataSource}.
 *
 * <p>The leak is <a href="https://issues.apache.org/jira/browse/DBCP-342">DBCP-342</a>. DBCP 2 fixes it, but no DBCP
 * 1.x release does. Remove this class when GeoTools moves to DBCP 2.
 */
public class LeakFreeStartBasicDataSource extends BasicDataSource {

    @Override
    protected synchronized DataSource createDataSource() throws SQLException {
        try {
            return super.createDataSource();
        } catch (SQLException | RuntimeException failure) {
            if (connectionPool != null) {
                try {
                    connectionPool.close();
                } catch (Exception e) {
                    failure.addSuppressed(e);
                }
                connectionPool = null;
            }
            // DBCP sets this before it preloads the initial connections. Left set, it would hand out the closed pool.
            dataSource = null;
            throw failure;
        }
    }
}
