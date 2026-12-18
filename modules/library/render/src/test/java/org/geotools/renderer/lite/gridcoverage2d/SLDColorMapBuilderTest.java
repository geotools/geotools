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
package org.geotools.renderer.lite.gridcoverage2d;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import java.awt.Color;
import java.awt.image.IndexColorModel;
import java.util.HashMap;
import java.util.Map;
import org.eclipse.imagen.media.classifier.LinearColorMap;
import org.eclipse.imagen.media.classifier.LinearColorMap.LinearColorMapType;
import org.eclipse.imagen.media.classifier.LinearColorMapElement;
import org.geotools.api.filter.FilterFactory;
import org.geotools.api.style.ColorMapEntry;
import org.geotools.factory.CommonFactoryFinder;
import org.geotools.filter.function.EnvFunction;
import org.geotools.styling.ColorMapEntryImpl;
import org.junit.Before;
import org.junit.Test;

public class SLDColorMapBuilderTest {
    private SLDColorMapBuilder builder;
    private ColorMapEntry entry;
    FilterFactory ff = CommonFactoryFinder.getFilterFactory();
    Map<String, Object> envValues;

    /** More entries than a 16 bit palette has indexes. */
    private static final int LARGE_MAP_ENTRIES = 70000;

    /** The colors the entries of an extended palette can use: its 65536 indexes, minus one for the gaps. */
    private static final int MAX_COLORS = 65535;

    // Fully opaque colors, as ARGB values.
    private static final int OPAQUE_RED = 0xFFFF0000;
    private static final int OPAQUE_BLUE = 0xFF0000FF;

    @Before
    public void setUp() {
        builder = new SLDColorMapBuilder();
        builder.setNumberColorMapEntries(1);
        builder.setLinearColorMapType(LinearColorMapType.TYPE_VALUES);

        entry = new ColorMapEntryImpl();
        entry.setColor(ff.literal("#000000"));
        entry.setQuantity(ff.literal(1.0));
        entry.setOpacity(ff.literal(1.0));
        entry.setLabel("label");

        envValues = new HashMap<>();
    }

    @Test
    public void testDynamicQuantity() {
        entry.setQuantity(ff.literal("${6.0+4.0}"));

        builder.addColorMapEntry(entry);
        LinearColorMap colorMap = builder.buildLinearColorMap();
        LinearColorMapElement[] domainElements = colorMap.getDomainElements();
        assertEquals(1, domainElements.length);
        assertEquals(10.0, domainElements[0].getInputMinimum(), 0.0);
        assertEquals(10.0, domainElements[0].getInputMaximum(), 0.0);
    }

    @Test
    public void testDynamicQuantityEnv() {
        EnvFunction.setLocalValue("quantity", 10.0);
        try {
            entry.setQuantity(ff.literal("${env('quantity')}"));

            builder.addColorMapEntry(entry);
            LinearColorMap colorMap = builder.buildLinearColorMap();
            LinearColorMapElement[] domainElements = colorMap.getDomainElements();
            assertEquals(1, domainElements.length);
            assertEquals(10.0, domainElements[0].getInputMinimum(), 0.0);
            assertEquals(10.0, domainElements[0].getInputMaximum(), 0.0);
        } finally {
            EnvFunction.clearLocalValues();
        }
    }

    @Test
    public void testDynamicColor() {
        entry.setColor(ff.literal("${strConcat('#FF','0000')}"));

        builder.addColorMapEntry(entry);
        LinearColorMap colorMap = builder.buildLinearColorMap();
        LinearColorMapElement[] domainElements = colorMap.getDomainElements();
        assertEquals(1, domainElements.length);
        assertEquals(1, domainElements[0].getColors().length);
        assertEquals(255, domainElements[0].getColors()[0].getRed());
        assertEquals(0, domainElements[0].getColors()[0].getGreen());
        assertEquals(0, domainElements[0].getColors()[0].getBlue());
    }

    @Test
    public void testDynamicColorEnv() {
        EnvFunction.setLocalValue("color", "#FF0000");
        try {
            entry.setColor(ff.literal("${env('color')}"));

            builder.addColorMapEntry(entry);
            LinearColorMap colorMap = builder.buildLinearColorMap();
            LinearColorMapElement[] domainElements = colorMap.getDomainElements();
            assertEquals(1, domainElements.length);
            assertEquals(1, domainElements[0].getColors().length);
            assertEquals(255, domainElements[0].getColors()[0].getRed());
            assertEquals(0, domainElements[0].getColors()[0].getGreen());
            assertEquals(0, domainElements[0].getColors()[0].getBlue());
        } finally {
            EnvFunction.clearLocalValues();
        }
    }

    @Test
    public void testDynamicOpacityEnv() {
        EnvFunction.setLocalValue("opacity", 0.5);
        try {
            entry.setOpacity(ff.literal("${env('opacity')}"));

            builder.addColorMapEntry(entry);
            LinearColorMap colorMap = builder.buildLinearColorMap();
            LinearColorMapElement[] domainElements = colorMap.getDomainElements();
            assertEquals(1, domainElements.length);
            assertEquals(1, domainElements[0].getColors().length);
            assertEquals(128, domainElements[0].getColors()[0].getAlpha());
        } finally {
            EnvFunction.clearLocalValues();
        }
    }

    @Test
    public void testDynamicOpacity() {
        entry.setOpacity(ff.literal("${0.25*2}"));

        builder.addColorMapEntry(entry);
        LinearColorMap colorMap = builder.buildLinearColorMap();
        LinearColorMapElement[] domainElements = colorMap.getDomainElements();
        assertEquals(1, domainElements.length);
        assertEquals(1, domainElements[0].getColors().length);
        assertEquals(128, domainElements[0].getColors()[0].getAlpha());
    }

    /** A map of 70000 entries in two colors builds a palette of two indexes, one per color. */
    @Test
    public void testSharedPaletteIndexes() {
        SLDColorMapBuilder largeBuilder = new SLDColorMapBuilder();
        largeBuilder
                .setExtendedColors(true)
                .setLinearColorMapType(LinearColorMapType.TYPE_VALUES)
                .setNumberColorMapEntries(LARGE_MAP_ENTRIES);
        for (int i = 0; i < LARGE_MAP_ENTRIES; i++) {
            largeBuilder.addColorMapEntry(entry(i, i % 2 == 0 ? "#FF0000" : "#0000FF"));
        }

        LinearColorMap colorMap = largeBuilder.buildLinearColorMap();

        LinearColorMapElement[] elements = colorMap.getDomainElements();
        assertEquals(LARGE_MAP_ENTRIES, elements.length);
        assertEquals(0, elements[0].getOutputMinimum(), 0);
        assertEquals(1, elements[1].getOutputMinimum(), 0);
        assertEquals(0, elements[LARGE_MAP_ENTRIES - 2].getOutputMinimum(), 0);
        assertEquals(1, elements[LARGE_MAP_ENTRIES - 1].getOutputMinimum(), 0);
        IndexColorModel palette = colorMap.getColorModel();
        assertEquals(2, palette.getMapSize());
        assertEquals(OPAQUE_RED, palette.getRGB(0));
        assertEquals(OPAQUE_BLUE, palette.getRGB(1));
    }

    @Test
    public void testTooManyColors() {
        SLDColorMapBuilder byteBuilder = new SLDColorMapBuilder();
        byteBuilder.setLinearColorMapType(LinearColorMapType.TYPE_VALUES).setNumberColorMapEntries(257);
        for (int i = 0; i < 256; i++) {
            byteBuilder.addColorMapEntry(entry(i, String.format("#%06X", i)));
        }

        IllegalArgumentException e =
                assertThrows(IllegalArgumentException.class, () -> byteBuilder.addColorMapEntry(entry(256, "#FFFFFF")));
        assertThat(e.getMessage(), containsString("max colors: 256, entries: 257"));
    }

    /** An extended map takes {@link #MAX_COLORS} colors and refuses one more. */
    @Test
    public void testTooManyExtendedColors() {
        SLDColorMapBuilder extendedBuilder = new SLDColorMapBuilder();
        extendedBuilder
                .setExtendedColors(true)
                .setLinearColorMapType(LinearColorMapType.TYPE_VALUES)
                .setNumberColorMapEntries(MAX_COLORS + 1);
        for (int i = 0; i < MAX_COLORS; i++) {
            extendedBuilder.addColorMapEntry(entry(i, String.format("#%06X", i)));
        }

        IllegalArgumentException e = assertThrows(
                IllegalArgumentException.class, () -> extendedBuilder.addColorMapEntry(entry(MAX_COLORS, "#FFFFFF")));
        assertThat(e.getMessage(), containsString("max colors: " + MAX_COLORS + ", entries: " + (MAX_COLORS + 1)));
    }

    /** The preserved values get the index right after the last color, however many entries share the colors. */
    @Test
    public void testPreservedValueAfterSharedColors() {
        SLDColorMapBuilder sharedBuilder = new SLDColorMapBuilder();
        sharedBuilder
                .setLinearColorMapType(LinearColorMapType.TYPE_VALUES)
                .setNumberColorMapEntries(3)
                .setColorForValuesToPreserve(Color.GREEN)
                .addValueToPreserve(-1);
        sharedBuilder.addColorMapEntry(entry(0, "#FF0000"));
        sharedBuilder.addColorMapEntry(entry(1, "#0000FF"));
        sharedBuilder.addColorMapEntry(entry(2, "#FF0000"));

        LinearColorMap colorMap = sharedBuilder.buildLinearColorMap();

        IndexColorModel palette = colorMap.getColorModel();
        assertEquals(3, palette.getMapSize());
        assertEquals(OPAQUE_RED, palette.getRGB(0));
        assertEquals(OPAQUE_BLUE, palette.getRGB(1));
        assertEquals(Color.GREEN.getRGB(), palette.getRGB(2));
    }

    private ColorMapEntry entry(double quantity, String color) {
        ColorMapEntry result = new ColorMapEntryImpl();
        result.setColor(ff.literal(color));
        result.setQuantity(ff.literal(quantity));
        return result;
    }
}
