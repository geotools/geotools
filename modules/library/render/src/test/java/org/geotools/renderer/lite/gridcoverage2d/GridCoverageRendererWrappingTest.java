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
package org.geotools.renderer.lite.gridcoverage2d;

import static org.junit.Assert.assertEquals;

import java.awt.Rectangle;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.awt.image.RenderedImage;
import java.util.List;
import org.eclipse.imagen.Interpolation;
import org.eclipse.imagen.RenderedOp;
import org.geotools.api.coverage.grid.Format;
import org.geotools.api.parameter.GeneralParameterValue;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.api.referencing.datum.PixelInCell;
import org.geotools.coverage.CoverageFactoryFinder;
import org.geotools.coverage.grid.GridCoverage2D;
import org.geotools.coverage.grid.GridEnvelope2D;
import org.geotools.coverage.grid.GridGeometry2D;
import org.geotools.coverage.grid.io.AbstractGridCoverage2DReader;
import org.geotools.geometry.GeneralBounds;
import org.geotools.geometry.jts.ReferencedEnvelope;
import org.geotools.referencing.CRS;
import org.geotools.referencing.crs.DefaultGeographicCRS;
import org.geotools.renderer.lite.RendererUtilities;
import org.junit.Test;

/** Checks the raster copies {@link GridCoverageRenderer} builds when continuous map wrapping is enabled. */
public class GridCoverageRendererWrappingTest {

    /** Reader returning a small constant coverage over its whole envelope, whatever the request */
    private static class SmallCoverageReader extends AbstractGridCoverage2DReader {

        /** Reads a {@code width} x {@code height} grid covering {@code envelope}, in the envelope CRS. */
        SmallCoverageReader(ReferencedEnvelope envelope, int width, int height) {
            this.crs = envelope.getCoordinateReferenceSystem();
            this.originalEnvelope = new GeneralBounds(envelope);
            this.originalGridRange = new GridEnvelope2D(0, 0, width, height);
            this.raster2Model =
                    new GridGeometry2D(originalGridRange, originalEnvelope).getGridToCRS(PixelInCell.CELL_CENTER);
            this.highestRes = new double[] {envelope.getWidth() / width, envelope.getHeight() / height};
            this.coverageName = "small";
        }

        @Override
        public Format getFormat() {
            return null;
        }

        @Override
        public GridCoverage2D read(GeneralParameterValue... parameters) {
            BufferedImage image = new BufferedImage(
                    originalGridRange.getSpan(0), originalGridRange.getSpan(1), BufferedImage.TYPE_3BYTE_BGR);
            return CoverageFactoryFinder.getGridCoverageFactory(null)
                    .create(coverageName, image, ReferencedEnvelope.reference(originalEnvelope));
        }
    }

    /**
     * Returns the number of images mosaicked together in the rendering chain, counting the inputs of a mosaic that
     * feeds another mosaic directly, or 1 if there is no mosaic.
     */
    private static int mosaicInputCount(RenderedImage image) {
        List<RenderedImage> sources = image.getSources();
        if (sources == null) {
            return 1;
        }
        if (isMosaic(image)) {
            int count = 0;
            for (RenderedImage source : sources) {
                count += isMosaic(source) ? mosaicInputCount(source) : 1;
            }
            return count;
        }
        return sources.stream()
                .mapToInt(GridCoverageRendererWrappingTest::mosaicInputCount)
                .max()
                .orElse(1);
    }

    private static boolean isMosaic(RenderedImage image) {
        return image instanceof RenderedOp op && "Mosaic".equalsIgnoreCase(op.getOperationName());
    }

    private RenderedImage render(ReferencedEnvelope mapExtent) throws Exception {
        // a 16 x 16 coverage over a 2 x 2 degrees square, stored in UTM 32N
        CoordinateReferenceSystem utm = CRS.decode("EPSG:32632", true);
        ReferencedEnvelope data =
                new ReferencedEnvelope(10, 12, 44, 46, DefaultGeographicCRS.WGS84).transform(utm, true);
        SmallCoverageReader reader = new SmallCoverageReader(data, 16, 16);

        // an 800 x 560 map in WGS84, with continuous map wrapping
        Rectangle screen = new Rectangle(0, 0, 800, 560);
        AffineTransform worldToScreen = RendererUtilities.worldToScreenTransform(mapExtent, screen);
        GridCoverageRenderer renderer =
                new GridCoverageRenderer(DefaultGeographicCRS.WGS84, mapExtent, screen, worldToScreen, null);
        renderer.setAdvancedProjectionHandlingEnabled(true);
        renderer.setWrapEnabled(true);
        return renderer.renderImage(
                reader, null, null, Interpolation.getInstance(Interpolation.INTERP_NEAREST), null, 256, 256);
    }

    /**
     * A CRS:84 request with a BBOX in metres is centred one million degrees east of the data. The raster gets the
     * copies of the default wrap window around the request centre.
     */
    @Test
    public void testRequestFarEast() throws Exception {
        ReferencedEnvelope mapExtent = new ReferencedEnvelope(-9e6, 11e6, -7e6, 7e6, DefaultGeographicCRS.WGS84);

        RenderedImage image = render(mapExtent);

        assertEquals(22, mosaicInputCount(image));
    }

    @Test
    public void testWorldThreeTimes() throws Exception {
        ReferencedEnvelope mapExtent = new ReferencedEnvelope(-540, 540, -90, 90, DefaultGeographicCRS.WGS84);

        RenderedImage image = render(mapExtent);

        assertEquals(3, mosaicInputCount(image));
    }
}
