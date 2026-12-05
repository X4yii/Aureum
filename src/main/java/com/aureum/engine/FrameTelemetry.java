package com.aureum.engine;

public final class FrameTelemetry {
    private long prepareFrameNs;
    private long dynLightsNs;
    private long alfheimFlushNs;
    private long drainDirtyNs;
    private long uploadNs;
    private long visibilityCullNs;
    private long discoverRadialNs;

    public void resetSkippedFrame(long prepareFrameNs) {
        this.prepareFrameNs = Math.max(0L, prepareFrameNs);
        this.dynLightsNs = 0L;
        this.alfheimFlushNs = 0L;
        this.drainDirtyNs = 0L;
        this.uploadNs = 0L;
        this.visibilityCullNs = 0L;
        this.discoverRadialNs = 0L;
    }

    public void setPrepareFrameNs(long ns) {
        this.prepareFrameNs = Math.max(0L, ns);
    }

    public void setDynLightsNs(long ns) {
        this.dynLightsNs = Math.max(0L, ns);
    }

    public void setAlfheimFlushNs(long ns) {
        this.alfheimFlushNs = Math.max(0L, ns);
    }

    public void setDrainDirtyNs(long ns) {
        this.drainDirtyNs = Math.max(0L, ns);
    }

    public void setUploadNs(long ns) {
        this.uploadNs = Math.max(0L, ns);
    }

    public void setVisibilityCullNs(long ns) {
        this.visibilityCullNs = Math.max(0L, ns);
    }

    public void setDiscoverRadialNs(long ns) {
        this.discoverRadialNs = Math.max(0L, ns);
    }

    public long getPrepareFrameNs() {
        return prepareFrameNs;
    }

    public long getDynLightsNs() {
        return dynLightsNs;
    }

    public long getAlfheimFlushNs() {
        return alfheimFlushNs;
    }

    public long getDrainDirtyNs() {
        return drainDirtyNs;
    }

    public long getUploadNs() {
        return uploadNs;
    }

    public long getVisibilityCullNs() {
        return visibilityCullNs;
    }

    public long getDiscoverRadialNs() {
        return discoverRadialNs;
    }
}
