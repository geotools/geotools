package org.geotools.renderer.lite;

import org.geotools.api.feature.simple.SimpleFeature;
import org.geotools.renderer.RenderListener;

public class CountingRenderListener implements RenderListener {
    public int features = 0;
    public int errors = 0;

    @Override
    public void featureRenderer(SimpleFeature feature) {
        features++;
    }

    @Override
    public void errorOccurred(Exception e) {
        errors++;
    }
}
