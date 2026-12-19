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

package org.geotools.renderer.lite;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import java.util.List;
import org.geotools.api.data.FeatureSource;
import org.geotools.api.data.Query;
import org.geotools.api.style.FeatureTypeStyle;
import org.geotools.api.style.Style;
import org.geotools.data.memory.MemoryDataStore;
import org.geotools.factory.CommonFactoryFinder;
import org.geotools.feature.simple.SimpleFeatureTypeBuilder;
import org.geotools.map.FeatureLayer;
import org.geotools.map.Layer;
import org.junit.Test;
import org.locationtech.jts.geom.LineString;

public class ZGroupLayerFactoryTest {

    @Test
    public void testMixedSortByAndUnsortedFeatureTypeStyles() throws Exception {
        SimpleFeatureTypeBuilder tb = new SimpleFeatureTypeBuilder();
        tb.setName("roads");
        tb.add("geom", LineString.class);
        tb.add("z", Integer.class);
        MemoryDataStore store = new MemoryDataStore();
        store.createSchema(tb.buildFeatureType());
        FeatureSource<?, ?> fs = store.getFeatureSource("roads");

        var sf = CommonFactoryFinder.getStyleFactory();
        Style style = sf.createStyle();

        FeatureTypeStyle ftsUnsorted = sf.createFeatureTypeStyle();
        style.featureTypeStyles().add(ftsUnsorted);

        FeatureTypeStyle ftsSorted = sf.createFeatureTypeStyle();
        ftsSorted.getOptions().put(FeatureTypeStyle.SORT_BY, "z");
        ftsSorted.getOptions().put(FeatureTypeStyle.SORT_BY_GROUP, "roads");
        style.featureTypeStyles().add(ftsSorted);

        Layer layer = new FeatureLayer(fs, style);
        ZGroupLayerFactory factory = new ZGroupLayerFactory();

        List<Layer> result = factory.filter(List.of(layer));

        assertNotNull(result);
        assertEquals(2, result.size());
        assertEquals(Query.ALL, result.get(0).getQuery());
    }
}
