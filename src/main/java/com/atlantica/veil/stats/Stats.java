package com.atlantica.veil.stats;

import java.util.concurrent.atomic.LongAdder;

/**
 * Low overhead counters; every hot path only increments a LongAdder.
 */
public final class Stats {

    public final LongAdder chunksMasked = new LongAdder();
    public final LongAdder chunksSkipped = new LongAdder();
    public final LongAdder chunksFallback = new LongAdder();
    public final LongAdder chunkNanos = new LongAdder();
    public final LongAdder surfacesAsync = new LongAdder();
    public final LongAdder surfacesSync = new LongAdder();
    public final LongAdder surfacesDropped = new LongAdder();
    public final LongAdder surfacesRetried = new LongAdder();
    public final LongAdder blockUpdates = new LongAdder();
    public final LongAdder multiBlockUpdates = new LongAdder();
    public final LongAdder blockEntities = new LongAdder();
    public final LongAdder revealBlocks = new LongAdder();
    public final LongAdder entityChecks = new LongAdder();
    public final LongAdder entitiesHidden = new LongAdder();
    public final LongAdder entitiesShown = new LongAdder();

    public void reset() {
        chunksMasked.reset();
        chunksSkipped.reset();
        chunksFallback.reset();
        chunkNanos.reset();
        surfacesAsync.reset();
        surfacesSync.reset();
        surfacesDropped.reset();
        surfacesRetried.reset();
        blockUpdates.reset();
        multiBlockUpdates.reset();
        blockEntities.reset();
        revealBlocks.reset();
        entityChecks.reset();
        entitiesHidden.reset();
        entitiesShown.reset();
    }
}
