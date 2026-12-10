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

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.geotools.api.coverage.grid.Format;
import org.geotools.api.parameter.GeneralParameterValue;
import org.geotools.api.parameter.ParameterValue;
import org.geotools.api.referencing.FactoryException;
import org.geotools.api.referencing.crs.CoordinateReferenceSystem;
import org.geotools.api.referencing.datum.PixelInCell;
import org.geotools.api.referencing.operation.TransformException;
import org.geotools.coverage.CoverageFactoryFinder;
import org.geotools.coverage.grid.GridCoverage2D;
import org.geotools.coverage.grid.GridEnvelope2D;
import org.geotools.coverage.grid.GridGeometry2D;
import org.geotools.coverage.grid.io.AbstractGridCoverage2DReader;
import org.geotools.coverage.grid.io.AbstractGridFormat;
import org.geotools.geometry.GeneralBounds;
import org.geotools.geometry.jts.ReferencedEnvelope;

/**
 * A reader for a very large single resolution raster, with no overviews and no data. Each read records the requested
 * {@link AbstractGridFormat#READ_GRIDGEOMETRY2D} and returns a tiny constant coverage over the requested part of the
 * raster. Tests can then check the read resolution without allocating the image a real reader would produce.
 */
class StubLayerReader extends AbstractGridCoverage2DReader {

    final List<GridGeometry2D> requests = new ArrayList<>();

    /**
     * @param crs the native CRS
     * @param envelope the native envelope
     * @param width the raster width, in pixels
     * @param height the raster height, in pixels
     */
    StubLayerReader(CoordinateReferenceSystem crs, ReferencedEnvelope envelope, int width, int height) {
        this.crs = crs;
        this.originalEnvelope = new GeneralBounds(envelope);
        this.originalGridRange = new GridEnvelope2D(0, 0, width, height);
        GridGeometry2D gg = new GridGeometry2D(originalGridRange, originalEnvelope);
        this.raster2Model = gg.getGridToCRS(PixelInCell.CELL_CENTER);
        this.highestRes = new double[] {envelope.getWidth() / width, envelope.getHeight() / height};
        this.numOverviews = 0;
        this.coverageName = "stub";
    }

    /** Builds a reader with the given pixel size, centered on the native envelope and covering it in whole pixels */
    static StubLayerReader centeredOn(
            CoordinateReferenceSystem crs, ReferencedEnvelope nativeEnvelope, double pixelSize) {
        int width = (int) Math.round(nativeEnvelope.getWidth() / pixelSize);
        int height = (int) Math.round(nativeEnvelope.getHeight() / pixelSize);
        double centerX = nativeEnvelope.getMedian(0);
        double centerY = nativeEnvelope.getMedian(1);
        double halfWidth = width * pixelSize / 2;
        double halfHeight = height * pixelSize / 2;
        ReferencedEnvelope envelope = new ReferencedEnvelope(
                centerX - halfWidth, centerX + halfWidth, centerY - halfHeight, centerY + halfHeight, crs);
        return new StubLayerReader(crs, envelope, width, height);
    }

    @Override
    public Format getFormat() {
        return null;
    }

    @Override
    public GridCoverage2D read(GeneralParameterValue... parameters) throws IOException {
        GridGeometry2D requested = null;
        if (parameters != null) {
            for (GeneralParameterValue p : parameters) {
                if (p != null
                        && AbstractGridFormat.READ_GRIDGEOMETRY2D
                                .getName()
                                .equals(p.getDescriptor().getName())) {
                    requested = (GridGeometry2D) ((ParameterValue<?>) p).getValue();
                }
            }
        }
        requests.add(requested);

        ReferencedEnvelope nativeEnvelope = ReferencedEnvelope.reference(originalEnvelope);
        ReferencedEnvelope area = nativeEnvelope;
        if (requested != null) {
            try {
                ReferencedEnvelope requestedArea =
                        ReferencedEnvelope.reference(requested.getEnvelope2D()).transform(crs, true);
                ReferencedEnvelope overlap = new ReferencedEnvelope(requestedArea.intersection(nativeEnvelope), crs);
                if (overlap.isEmpty() || overlap.getWidth() <= 0 || overlap.getHeight() <= 0) {
                    return null;
                }
                area = overlap;
            } catch (TransformException | FactoryException e) {
                throw new IOException(e);
            }
        }
        BufferedImage image = new BufferedImage(4, 4, BufferedImage.TYPE_3BYTE_BGR);
        return CoverageFactoryFinder.getGridCoverageFactory(null).create("stub", image, area);
    }
}
