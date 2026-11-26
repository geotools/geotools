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
package org.geotools.vectormosaic;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import org.geotools.api.data.FeatureReader;
import org.geotools.api.data.Query;
import org.geotools.api.data.QueryCapabilities;
import org.geotools.api.feature.simple.SimpleFeature;
import org.geotools.api.feature.simple.SimpleFeatureType;
import org.geotools.api.filter.sort.SortBy;
import org.geotools.data.DataUtilities;
import org.geotools.data.property.PropertyDataStore;
import org.geotools.data.property.PropertyFeatureSource;
import org.geotools.data.sort.SortedFeatureReader;
import org.geotools.data.store.ContentEntry;
import org.geotools.data.store.ContentFeatureSource;
import org.geotools.util.factory.Hints;

/**
 * A property store that sorts natively the sorts a predicate accepts. It records the sort and the hints of every query
 * it reads. {@link #canSort(SortBy...)} tells ContentFeatureSource which sorts the store does itself.
 */
class SortingPropertyDataStore extends PropertyDataStore {

    final List<List<SortBy>> sorts = new ArrayList<>();

    final List<Hints> queryHints = new ArrayList<>();

    private final Predicate<SortBy[]> nativeSort;

    /** Builds a store that sorts only the natural order natively */
    SortingPropertyDataStore(File dir) {
        this(dir, SortingPropertyDataStore::isNaturalOrder);
    }

    SortingPropertyDataStore(File dir, Predicate<SortBy[]> nativeSort) {
        super(dir);
        this.nativeSort = nativeSort;
    }

    /** Returns true if the store sorts the query itself. A subclass can claim more than it sorts. */
    boolean canSort(SortBy... sortBy) {
        return nativeSort.test(sortBy);
    }

    private static boolean isNaturalOrder(SortBy... sortBy) {
        return sortBy != null && sortBy.length == 1 && sortBy[0] == SortBy.NATURAL_ORDER;
    }

    @Override
    protected ContentFeatureSource createFeatureSource(ContentEntry entry) {
        return new SortingFeatureSource(entry);
    }

    private class SortingFeatureSource extends PropertyFeatureSource {

        SortingFeatureSource(ContentEntry entry) {
            super(entry, Query.ALL);
        }

        @Override
        protected QueryCapabilities buildQueryCapabilities() {
            return new QueryCapabilities() {
                @Override
                public boolean supportsSorting(SortBy... sortBy) {
                    return nativeSort.test(sortBy);
                }
            };
        }

        @Override
        protected boolean canSort(Query query) {
            return SortingPropertyDataStore.this.canSort(query.getSortBy());
        }

        @Override
        protected FeatureReader<SimpleFeatureType, SimpleFeature> getReaderInternal(Query query) throws IOException {
            SortBy[] sortBy = query.getSortBy();
            sorts.add(sortBy == null ? List.of() : List.of(sortBy));
            queryHints.add(query.getHints());
            FeatureReader<SimpleFeatureType, SimpleFeature> reader = super.getReaderInternal(query);
            // the property file is in natural order already
            if (sortBy == null || sortBy.length == 0 || isNaturalOrder(sortBy) || !nativeSort.test(sortBy)) {
                return reader;
            }
            return new SortedFeatureReader(DataUtilities.simple(reader), query);
        }
    }
}
