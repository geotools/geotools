/*
 *    GeoTools - The Open Source Java GIS Toolkit
 *    http://geotools.org
 *
 *    (C) 2015, Open Source Geospatial Foundation (OSGeo)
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
package org.geotools.jdbc;

import static org.geotools.jdbc.SQLDialect.BASE_DBMS_CAPABILITIES;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.mockrunner.mock.jdbc.JDBCMockObjectFactory;
import com.mockrunner.mock.jdbc.MockConnection;
import com.mockrunner.mock.jdbc.MockDataSource;
import com.mockrunner.mock.jdbc.MockDatabaseMetaData;
import com.mockrunner.mock.jdbc.MockPreparedStatement;
import com.mockrunner.mock.jdbc.MockResultSet;
import com.mockrunner.mock.jdbc.MockStatement;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DatabaseMetaData;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.geotools.api.data.Query;
import org.geotools.api.data.Transaction;
import org.geotools.api.feature.simple.SimpleFeature;
import org.geotools.api.feature.simple.SimpleFeatureType;
import org.geotools.api.feature.type.GeometryDescriptor;
import org.geotools.api.filter.Filter;
import org.geotools.api.filter.expression.NilExpression;
import org.geotools.data.DefaultTransaction;
import org.geotools.data.jdbc.FilterToSQL;
import org.geotools.factory.CommonFactoryFinder;
import org.geotools.feature.simple.SimpleFeatureTypeBuilder;
import org.geotools.feature.visitor.Aggregate;
import org.geotools.feature.visitor.CountVisitor;
import org.geotools.feature.visitor.GroupByVisitor;
import org.geotools.util.factory.Hints;
import org.junit.Assert;
import org.junit.Test;
import org.locationtech.jts.geom.Envelope;
import org.locationtech.jts.geom.Geometry;
import org.locationtech.jts.geom.GeometryFactory;

/** @author Dean Povey */
public class JDBCDataStoreTest {

    // Subtype of the requested mapping type.  This is used in the mapping initialisation test
    // as it triggers the code path that previously led to a ConcurrentModificationException.
    public static class DateSubClass extends Timestamp {

        public DateSubClass(long time) {
            super(time);
        }
    }

    @Test
    public void testMappingInitialisationIsThreadSafe() throws InterruptedException, ExecutionException {
        // This test attempts to exercise a race condition on initialisation of mappings.  It is
        // caused when
        // two threads simultaneously try to access mapping of SQL types for a datastore.  This
        // previously led to a ConcurrentModificationException. (c.f. GEOT-4506)
        int nThreads = Math.min(Runtime.getRuntime().availableProcessors(), 2);
        ExecutorService executorService = Executors.newFixedThreadPool(nThreads);

        for (int i = 0; i < 100; i++) {
            final CountDownLatch latch = new CountDownLatch(nThreads);
            final JDBCDataStore jdbcDataStore = new JDBCDataStore();
            SQLDialect sqlDialect = new BasicSQLDialect(jdbcDataStore) {
                @Override
                public void encodeGeometryValue(Geometry value, int dimension, int srid, StringBuffer sql)
                        throws IOException {}

                @Override
                public void encodeGeometryEnvelope(String tableName, String geometryColumn, StringBuffer sql) {}

                @Override
                public Envelope decodeGeometryEnvelope(ResultSet rs, int column, Connection cx)
                        throws SQLException, IOException {
                    return null;
                }

                @Override
                public Geometry decodeGeometryValue(
                        GeometryDescriptor descriptor,
                        ResultSet rs,
                        String column,
                        GeometryFactory factory,
                        Connection cx,
                        Hints hints)
                        throws IOException, SQLException {
                    return null;
                }
            };
            jdbcDataStore.setSQLDialect(sqlDialect);
            List<Future> futures = new ArrayList<>();
            for (int j = 0; j < nThreads; j++) {
                Future f = executorService.submit(() -> {
                    try {
                        // Get all the threads to the same point to increase the
                        // likelihood
                        // of finding the issue
                        latch.countDown();
                        latch.await();
                    } catch (InterruptedException e) {
                        Thread.interrupted();
                        return;
                    }
                    jdbcDataStore.getMapping(DateSubClass.class);
                });
                futures.add(f);
            }
            for (Future future : futures) {
                future.get();
            }
        }
        executorService.shutdown();
        executorService.awaitTermination(30, TimeUnit.SECONDS);
    }

    /**
     * The sql type mappings must not be visible to other threads until they are fully populated. Otherwise a thread
     * reading them while another thread is still initializing them can fail to map a column type, and the column is
     * then silently dropped from the feature type (GEOT-8056).
     *
     * <p>The race window is too small to hit reliably with free running threads, so the test opens it on purpose: the
     * dialect below pauses the first thread that registers each mapping, after it has added only some of the entries.
     * While those threads are paused, the test thread looks up a mapping that has not been added yet. Before the fix
     * the partially filled map was already stored in the field, so the lookup returned <code>null</code>. With the fix
     * the field is still <code>null</code> at that point, so the test thread builds its own complete map instead.
     */
    @Test
    public void testMappingsNotVisibleWhilePartiallyInitialized() throws Exception {
        // counted down by each of the two worker threads once it is paused inside a register method
        final CountDownLatch halfway = new CountDownLatch(2);
        // counted down by the test thread to let the paused worker threads finish registering
        final CountDownLatch release = new CountDownLatch(1);
        // make sure only the first call of each register method pauses, later calls (from the test thread) run through
        final AtomicBoolean typeBlocked = new AtomicBoolean();
        final AtomicBoolean typeNameBlocked = new AtomicBoolean();
        final JDBCDataStore store = new JDBCDataStore();
        SQLDialect dialect = new BasicSQLDialect(store) {
            @Override
            public void registerSqlTypeToClassMappings(Map<Integer, Class<?>> mappings) {
                // register a first entry, so the map is partially filled while paused (Types.INTEGER is still
                // missing, it is added by super)
                mappings.put(Types.VARCHAR, String.class);
                if (typeBlocked.compareAndSet(false, true)) {
                    pause(halfway, release);
                }
                super.registerSqlTypeToClassMappings(mappings);
            }

            @Override
            public void registerSqlTypeNameToClassMappings(Map<String, Class<?>> mappings) {
                // same as above, "int4" is only added after the pause
                mappings.put("varchar", String.class);
                if (typeNameBlocked.compareAndSet(false, true)) {
                    pause(halfway, release);
                }
                super.registerSqlTypeNameToClassMappings(mappings);
                // the base dialect registers no type names, so add the one a database dialect such as PostGIS would
                mappings.put("int4", Integer.class);
            }

            @Override
            public void encodeGeometryValue(Geometry value, int dimension, int srid, StringBuffer sql)
                    throws IOException {}

            @Override
            public void encodeGeometryEnvelope(String tableName, String geometryColumn, StringBuffer sql) {}

            @Override
            public Envelope decodeGeometryEnvelope(ResultSet rs, int column, Connection cx)
                    throws SQLException, IOException {
                return null;
            }

            @Override
            public Geometry decodeGeometryValue(
                    GeometryDescriptor descriptor,
                    ResultSet rs,
                    String column,
                    GeometryFactory factory,
                    Connection cx,
                    Hints hints)
                    throws IOException, SQLException {
                return null;
            }
        };
        store.setSQLDialect(dialect);

        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            // these two threads start initializing the mappings, and stop half way through
            // (one thread per map, getMapping(int) and getMapping(String) initialize different maps)
            Future<Class<?>> byType = executor.submit(() -> store.getMapping(Types.INTEGER));
            Future<Class<?>> byTypeName = executor.submit(() -> store.getMapping("int4"));
            // wait until both are paused, from here on the race window is held open
            Assert.assertTrue(halfway.await(10, TimeUnit.SECONDS));

            // a partially populated mapping must not be visible to other threads: before the fix these lookups used
            // the paused threads' maps, which only contain the varchar entries, and returned null
            Assert.assertEquals(Integer.class, store.getMapping(Types.INTEGER));
            Assert.assertEquals(Integer.class, store.getMapping("int4"));

            // let the paused threads finish, they must also end up with complete mappings
            release.countDown();
            Assert.assertEquals(Integer.class, byType.get(10, TimeUnit.SECONDS));
            Assert.assertEquals(Integer.class, byTypeName.get(10, TimeUnit.SECONDS));
        } finally {
            // never leave the worker threads paused, even if an assertion failed
            release.countDown();
            executor.shutdownNow();
        }
    }

    /** Signals that the calling thread reached the pause point, then blocks until the test releases it. */
    private static void pause(CountDownLatch halfway, CountDownLatch release) {
        halfway.countDown();
        try {
            if (!release.await(10, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Timed out waiting to resume mapping initialization");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    @Test(expected = IOException.class)
    public void testCheckAllInsertedPositive() throws IOException {
        JDBCDataStore.checkAllInserted(new int[0], 0);
        JDBCDataStore.checkAllInserted(new int[] {1, 1, 1}, 3);
        JDBCDataStore.checkAllInserted(new int[] {3}, 3);
        JDBCDataStore.checkAllInserted(new int[] {1, 1, 0}, 3);
    }

    @Test
    @SuppressWarnings("PMD.CloseResource") // mock resources
    public void testReaderCallback() throws Exception {
        JDBCReaderCallback callback = mock(JDBCReaderCallback.class);

        JDBCDataStore store = new JDBCDataStore();
        store.setNamespaceURI("http://geotools.org");
        store.setPrimaryKeyFinder(new PrimaryKeyFinder() {
            @Override
            public PrimaryKey getPrimaryKey(JDBCDataStore store, String schema, String table, Connection cx)
                    throws SQLException {
                return new NullPrimaryKey(table);
            }
        });
        store.setCallbackFactory(new JDBCCallbackFactory() {
            @Override
            public String getName() {
                return "mock";
            }

            @Override
            public JDBCReaderCallback createReaderCallback() {
                return callback;
            }
        });
        store.setFeatureFactory(CommonFactoryFinder.getFeatureFactory(null));

        JDBCMockObjectFactory jdbcMock = new JDBCMockObjectFactory();
        store.setDataSource(jdbcMock.getMockDataSource());

        MockResultSet tableTypes = new MockResultSet("tableTypes");
        tableTypes.addColumn("TABLE_TYPE", Arrays.asList("TABLE"));

        MockResultSet tables = new MockResultSet("tables");
        tables.addColumn("TABLE_NAME", Arrays.asList("foo"));
        tables.addColumn("TABLE_SCHEM", Arrays.asList(""));

        MockDatabaseMetaData meta = new MockDatabaseMetaData();
        meta.setTableTypes(tableTypes);
        meta.setTables(tables);

        MockConnection cx = jdbcMock.getMockConnection();
        cx.setMetaData(meta);

        BasicSQLDialect dialect = mock(BasicSQLDialect.class);
        when(dialect.getDesiredTablesType()).thenReturn(new String[] {"TABLE"});
        when(dialect.includeTable(anyString(), anyString(), any(Connection.class)))
                .thenReturn(true);

        store.setSQLDialect(dialect);

        SimpleFeatureTypeBuilder tb = new SimpleFeatureTypeBuilder();
        tb.setName("foo");
        tb.setNamespaceURI("http://geotools.org");
        tb.add("name", String.class);

        JDBCFeatureSource source = mock(JDBCFeatureSource.class);
        when(source.getDataStore()).thenReturn(store);

        MockResultSet rowData = new MockResultSet("foo");
        rowData.addColumn("name", Arrays.asList("foo", "bar", "baz"));
        rowData.setStatement(new MockStatement(cx));

        JDBCFeatureReader reader = new JDBCFeatureReader(rowData, cx, 0, source, tb.buildFeatureType(), new Query());
        while (reader.hasNext()) {
            reader.next();
        }

        verify(callback, times(1)).init(reader);
        verify(callback, times(4)).beforeNext(rowData);
        verify(callback, times(3)).afterNext(rowData, true);
        verify(callback, times(1)).afterNext(rowData, false);
        verify(callback, times(1)).finish(reader);
    }

    @Test
    @SuppressWarnings({"PMD.EmptyControlStatement", "PMD.UnusedLocalVariable"})
    public void testGetConnectionAutocommit() throws Exception {

        JDBCMockObjectFactory jdbcMock = new JDBCMockObjectFactory();
        MockDataSource dataSource = jdbcMock.getMockDataSource();
        dataSource.setupConnection(jdbcMock.getMockConnection());
        JDBCDataStore store = new JDBCDataStore();
        store.setSQLDialect(mock(BasicSQLDialect.class));
        store.setDataSource(dataSource);

        try (Connection conn = store.getConnection(Transaction.AUTO_COMMIT)) {
            Assert.assertEquals(Boolean.TRUE, conn.getAutoCommit());
        }

        try (Transaction transaction = new DefaultTransaction();
                Connection conn2 = store.getConnection(transaction)) {
            Assert.assertEquals(Boolean.FALSE, conn2.getAutoCommit());
        }

        Assert.assertThrows(Exception.class, () -> {
            try (Connection connection = store.getConnection((Transaction) null)) {}
        });
    }

    @Test
    public void testSplitFilterByVisitAggregateValue() throws Exception {
        JDBCDataStore store = new JDBCDataStore();
        store.aggregateFunctions = new HashMap<>();
        store.aggregateFunctions.put(CountVisitor.class, "COUNT");
        BasicSQLDialect sqlDialect = mock(BasicSQLDialect.class);
        when(sqlDialect.isGroupBySupported()).thenReturn(true);
        FilterToSQL f2s = new FilterToSQL();
        f2s.setCapabilities(BASE_DBMS_CAPABILITIES);
        when(sqlDialect.createFilterToSQL()).thenReturn(f2s);
        Filter[] filters = new Filter[2];
        filters[0] = Filter.EXCLUDE;
        filters[1] = Filter.EXCLUDE;
        when(sqlDialect.splitFilter(any(), any())).thenReturn(filters);
        store.setSQLDialect(sqlDialect);
        GroupByVisitor groupVisitor =
                new GroupByVisitor(Aggregate.COUNT, NilExpression.NIL, Collections.emptyList(), null);
        Query query = mock(Query.class);
        when(query.getFilter()).thenReturn(Filter.INCLUDE);
        SimpleFeatureType featureType = mock(SimpleFeatureType.class);
        when(query.getTypeName()).thenReturn("test");
        store.visitAggregateValue(groupVisitor, featureType, query, null);
        verify(sqlDialect, times(1)).splitFilter(any(), any());
    }

    @SuppressWarnings("PMD.CloseResource") // mock resources
    @Test
    public void testSetInsertParams() throws Exception {
        JDBCDataStore store = new JDBCDataStore();
        PreparedStatementSQLDialect sqlDialect = mock(PreparedStatementSQLDialect.class);
        store.setSQLDialect(sqlDialect);
        Connection cx = new JDBCMockObjectFactory().getMockConnection();
        PreparedStatement ps = new MockPreparedStatement(cx, "");
        SimpleFeatureTypeBuilder tb = new SimpleFeatureTypeBuilder();
        tb.setName("foo");
        tb.setNamespaceURI("http://geotools.org");
        tb.add("name", String.class);
        SimpleFeatureType featureType = tb.buildFeatureType();
        SimpleFeature feature = mock(SimpleFeature.class);
        when(feature.getType()).thenReturn(featureType);
        when(feature.getAttribute("name")).thenReturn("Test Name");
        KeysFetcher kf = mock(KeysFetcher.class);

        store.setInsertParameters(ps, featureType, feature, kf, sqlDialect, cx);

        verify(sqlDialect).setValue("Test Name", String.class, featureType.getDescriptor("name"), ps, 1, cx);
    }

    /** Helper class to hold the setup for insert tests */
    private static class InsertTestSetup {
        JDBCDataStore store;
        PreparedStatement ps;
        Connection cx;
        SimpleFeatureType featureType;
        Collection<SimpleFeature> collection;

        /**
         * Creates the connection metadata for insert tests with auto-generated keys.
         *
         * @param table Name of the table to generate metadata for
         */
        @SuppressWarnings({"PMD.CheckResultSet"}) // mock resources
        private static DatabaseMetaData mockConnectionMetaData(String table) throws Exception {
            DatabaseMetaData metaData = mock(DatabaseMetaData.class);
            when(metaData.getSearchStringEscape()).thenReturn("");

            // Mock table types result set
            ResultSet tableTypesRs = mock(ResultSet.class);
            when(tableTypesRs.next()).thenReturn(true, false);
            when(tableTypesRs.getString("TABLE_TYPE")).thenReturn("TABLE");
            when(metaData.getTableTypes()).thenReturn(tableTypesRs);

            // Mock tables result set
            ResultSet tablesRs = mock(ResultSet.class);
            when(tablesRs.next()).thenReturn(true, false);
            when(tablesRs.getString("TABLE_SCHEM")).thenReturn("bar");
            when(tablesRs.getString("TABLE_NAME")).thenReturn(table);
            when(metaData.getTables(any(), any(), any(), any())).thenReturn(tablesRs);

            // Mock primary keys result set
            ResultSet keyRs = mock(ResultSet.class);
            when(keyRs.next()).thenReturn(true, false);
            when(keyRs.getString("COLUMN_NAME")).thenReturn("ID");
            when(keyRs.getInt("DATA_TYPE")).thenReturn(1);
            when(metaData.getPrimaryKeys(null, null, table)).thenReturn(keyRs);

            // Mock columns result set
            ResultSet columnsRs = mock(ResultSet.class);
            when(columnsRs.next()).thenReturn(true, false);
            when(columnsRs.getString("COLUMN_NAME")).thenReturn("ID");
            when(columnsRs.getInt("DATA_TYPE")).thenReturn(1);
            when(metaData.getColumns(null, null, table, "ID")).thenReturn(columnsRs);

            return metaData;
        }
    }

    /**
     * Creates a common setup for insert tests with auto-generated keys.
     *
     * @param batchInsertSize the batch size to configure
     * @param supportsBatchGeneratedKeys whether the dialect supports batch generated keys
     */
    @SuppressWarnings({"PMD.CheckResultSet"}) // mock resources
    private InsertTestSetup setupInsertTest(int batchInsertSize, boolean supportsBatchGeneratedKeys) throws Exception {
        final String table = "foo";
        final String schema = "bar";

        InsertTestSetup setup = new InsertTestSetup();

        setup.store = new JDBCDataStore();
        setup.store.setNamespaceURI(schema);
        setup.store.setBatchInsertSize(batchInsertSize);

        DatabaseMetaData metaData = InsertTestSetup.mockConnectionMetaData(table);

        setup.ps = mock(PreparedStatement.class);
        setup.cx = mock(Connection.class);
        when(setup.cx.getMetaData()).thenReturn(metaData);
        when(setup.cx.prepareStatement(anyString(), any(String[].class))).thenReturn(setup.ps);

        PreparedStatementSQLDialect sqlDialect = mock(PreparedStatementSQLDialect.class);
        when(sqlDialect.supportsBatchGeneratedKeys()).thenReturn(supportsBatchGeneratedKeys);
        when(sqlDialect.includeTable(schema, table, setup.cx)).thenReturn(true);
        when(sqlDialect.getDesiredTablesType()).thenReturn(new String[] {"TABLE"});
        when(sqlDialect.lookupGeneratedValuesPostInsert()).thenReturn(true);
        setup.store.setSQLDialect(sqlDialect);

        DataSource ds = mock(DataSource.class);
        setup.store.setDataSource(ds);
        when(ds.getConnection()).thenReturn(setup.cx);

        PrimaryKeyFinder pkFinder = mock(PrimaryKeyFinder.class);
        PrimaryKey pk = new PrimaryKey(table, Arrays.asList(new AutoGeneratedPrimaryKeyColumn("ID", Integer.class)));
        when(pkFinder.getPrimaryKey(any(), any(), any(), any())).thenReturn(pk);
        setup.store.setPrimaryKeyFinder(pkFinder);

        SimpleFeatureTypeBuilder tb = new SimpleFeatureTypeBuilder();
        tb.setName(table);
        tb.setNamespaceURI("bar");
        tb.add("name", String.class);
        setup.featureType = tb.buildFeatureType();

        SimpleFeature feature = mock(SimpleFeature.class);
        when(feature.getAttribute("name")).thenReturn("Test Name");
        Map<Object, Object> userData = new HashMap<>();
        when(feature.getUserData()).thenReturn(userData);

        setup.collection = List.of(feature);

        // Mock the generated keys ResultSet
        ResultSet generatedKeysRs = mock(ResultSet.class);
        when(generatedKeysRs.next()).thenReturn(true, false);
        when(generatedKeysRs.getObject(1)).thenReturn(123);
        when(setup.ps.getGeneratedKeys()).thenReturn(generatedKeysRs);

        return setup;
    }

    /** Test that batch insert is used when dialect supports it */
    @Test
    public void testBatchInsertWithAutoGeneratedKey() throws Exception {
        InsertTestSetup setup = setupInsertTest(1, true);

        when(setup.ps.executeBatch()).thenReturn(new int[] {1});

        setup.store.insert(setup.collection, setup.featureType, setup.cx);

        verify(setup.ps, times(1)).executeBatch();
        verify(setup.ps, never()).executeUpdate();
    }

    /** Test that single insert is used when the dialect does not return generated keys and batch size is one */
    @Test
    public void testSingleInsertWithAutoGeneratedKey() throws Exception {
        InsertTestSetup setup = setupInsertTest(1, false);

        when(setup.ps.executeUpdate()).thenReturn(1);

        setup.store.insert(setup.collection, setup.featureType, setup.cx);

        verify(setup.ps, times(1)).executeUpdate();
        verify(setup.ps, never()).executeBatch();
    }

    /** Test that batch insert is used when the dialect does not return generated keys and batch size more than one */
    @Test
    public void testBatchInsertWithoutAutoGeneratedKey() throws Exception {
        InsertTestSetup setup = setupInsertTest(100, false);

        when(setup.ps.executeBatch()).thenReturn(new int[] {1});

        setup.store.insert(setup.collection, setup.featureType, setup.cx);

        verify(setup.ps, times(1)).executeBatch();
        verify(setup.ps, never()).executeUpdate();
    }
}
