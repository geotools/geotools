/*
 *    GeoTools - The Open Source Java GIS Toolkit
 *    http://geotools.org
 *
 *    (C) 2019, Open Source Geospatial Foundation (OSGeo)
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
 *
 */

package org.geotools.mbtiles;

import static org.geotools.jdbc.JDBCDataStoreFactory.DATASOURCE;
import static org.geotools.jdbc.JDBCDataStoreFactory.NAMESPACE;
import static org.geotools.jdbc.JDBCDataStoreFactory.PASSWD;

import java.io.File;
import java.io.IOException;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import javax.sql.DataSource;
import org.apache.commons.dbcp.BasicDataSource;
import org.geotools.api.data.DataStore;
import org.geotools.api.data.DataStoreFactorySpi;
import org.geotools.api.data.Parameter;
import org.geotools.data.DataUtilities;
import org.geotools.data.jdbc.datasource.DBCPDataSource;
import org.geotools.data.jdbc.datasource.LeakFreeStartBasicDataSource;
import org.geotools.jdbc.JDBCDataStoreFactory;
import org.sqlite.SQLiteConfig;
import org.sqlite.javax.SQLiteConnectionPoolDataSource;

public class MBTilesDataStoreFactory implements DataStoreFactorySpi {

    private static final String MBTILES_DBTYPE = "mbtiles";

    private static final long IDLE_TIMEOUT_MS = 60_000;

    /** Each idle connection keeps a file handle open, so idle connections are capped. */
    private static final int MAX_IDLE = 32;

    /** parameter for database type */
    public static final Param DBTYPE = new Param(
            "dbtype", String.class, "Type", true, MBTILES_DBTYPE, Collections.singletonMap(Parameter.LEVEL, "program"));

    /** optional user parameter */
    public static final Param USER = new Param(
            JDBCDataStoreFactory.USER.key,
            JDBCDataStoreFactory.USER.type,
            JDBCDataStoreFactory.USER.description,
            false,
            JDBCDataStoreFactory.USER.sample);

    public static final Param DATABASE =
            new Param("database", File.class, "Database", true, null, Collections.singletonMap(Param.EXT, "mbtiles"));

    @Override
    public String getDisplayName() {
        return "MBTiles with vector tiles";
    }

    @Override
    public String getDescription() {
        return getDisplayName();
    }

    @Override
    public Param[] getParametersInfo() {
        LinkedHashMap<String, Param> map = new LinkedHashMap<>();
        setupParameters(map);

        return map.values().toArray(new Param[map.size()]);
    }

    protected void setupParameters(Map<String, Param> parameters) {
        parameters.put(DBTYPE.key, DBTYPE);
        parameters.put(DATABASE.key, DATABASE);
        parameters.put(NAMESPACE.key, NAMESPACE);
        parameters.put(USER.key, USER);
        parameters.put(PASSWD.key, PASSWD);
    }

    @Override
    public boolean isAvailable() {
        try {
            // check if the sqlite-jdbc driver is in the classpath
            Class.forName("org.sqlite.JDBC");

            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    @Override
    public DataStore createNewDataStore(Map<String, ?> params) throws IOException {
        return null;
    }

    @Override
    public DataStore createDataStore(Map<String, ?> params) throws IOException {
        // datasource
        // check if the DATASOURCE parameter was supplied, it takes precendence
        DataSource ds = (DataSource) DATASOURCE.lookUp(params);
        String namespace = (String) NAMESPACE.lookUp(params);
        if (ds != null) {
            return new MBTilesDataStore(namespace, new MBTilesFile(ds));
        }

        // the factory owns this pool: it closes it on dispose, or at once when the file is not a vector tiles MBTiles
        MBTilesFile file = new MBTilesFile(createPooledDataSource(params));
        try {
            return new MBTilesDataStore(namespace, file) {
                @Override
                public void dispose() {
                    super.dispose();
                    file.close();
                }
            };
        } catch (IOException | RuntimeException e) {
            file.close();
            throw e;
        }
    }

    /** Uses the same SQLite settings as the GeoPackage data store. A change here probably belongs there too. */
    protected DataSource createDataSource(Map<String, ?> params, boolean readOnly) throws IOException {
        // callers open MBTilesFile(File) for one read or write and then close it, so a pool would only add cost
        SQLiteConnectionPoolDataSource ds = new SQLiteConnectionPoolDataSource(createConfig(readOnly));
        ds.setUrl(getJDBCUrl(params));

        return ds;
    }

    /**
     * Creates a read-only pool with the same pool settings as the GeoPackage data store. Reusing connections saves the
     * file open and the schema parse. Idle connections close 60 to 90 seconds after their last use.
     */
    private DataSource createPooledDataSource(Map<String, ?> params) throws IOException {
        BasicDataSource ds = new LeakFreeStartBasicDataSource();
        ds.setDriverClassName("org.sqlite.JDBC");
        ds.setUrl(getJDBCUrl(params));
        Properties properties = createConfig(true).toProperties();
        for (String name : properties.stringPropertyNames()) {
            ds.addConnectionProperty(name, properties.getProperty(name));
        }
        ds.setMaxActive(-1); // no limit, threads never wait for a connection
        ds.setMaxIdle(MAX_IDLE);
        ds.setMinEvictableIdleTimeMillis(IDLE_TIMEOUT_MS);
        ds.setTimeBetweenEvictionRunsMillis(IDLE_TIMEOUT_MS / 2);
        ds.setNumTestsPerEvictionRun(-1); // check all idle connections on each run
        return new DBCPDataSource(ds);
    }

    private static SQLiteConfig createConfig(boolean readOnly) {
        SQLiteConfig config = new SQLiteConfig();
        config.setSharedCache(true);
        config.enableLoadExtension(true);
        if (readOnly) {
            config.setReadOnly(true);
            config.setPragma(SQLiteConfig.Pragma.SYNCHRONOUS, "OFF");
        }
        return config;
    }

    private String getJDBCUrl(Map<String, ?> params) throws IOException {
        File db = (File) DATABASE.lookUp(params);
        if (db.getPath().startsWith("file:")) {
            db = new File(db.getPath().substring(5));
        }
        return "jdbc:sqlite:" + db;
    }

    @Override
    public boolean canProcess(Map<String, ?> params) {
        if (!DataUtilities.canProcess(params, getParametersInfo())) {
            return false;
        }
        return checkDBType(params);
    }

    protected final boolean checkDBType(Map<String, ?> params) {
        try {
            String type = (String) DBTYPE.lookUp(params);

            if (MBTILES_DBTYPE.equals(type)) {
                return true;
            }

            return false;
        } catch (IOException e) {
            return false;
        }
    }
}
