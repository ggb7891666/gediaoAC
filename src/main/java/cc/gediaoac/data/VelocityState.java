package cc.gediaoac.data;

/**
 * The knockback that the server told the client about. We do not depend on transactions or
 * ping: the window is wall-clock based and only lightly extended by measured ping.
 */
public final class VelocityState {

    public volatile boolean pending;
    public volatile long startNanos;
    public volatile long windowNanos;
    public volatile double vx, vy, vz;
    public volatile double maxHorizontal;
    public volatile double maxRise;
    public volatile double preSpeed;
    public volatile boolean exempt;
    public volatile double pingCompensationNanos;

    public synchronized void begin(double vx, double vy, double vz, long now, long windowNanos,
                                   double preSpeed, boolean exempt) {
        this.vx = vx;
        this.vy = vy;
        this.vz = vz;
        this.startNanos = now;
        this.windowNanos = windowNanos;
        this.maxHorizontal = 0D;
        this.maxRise = 0D;
        this.preSpeed = preSpeed;
        this.exempt = exempt;
        this.pending = true;
    }

    public synchronized void observe(double horizontal, double deltaY, long now) {
        if (!pending) return;
        if (now - startNanos > windowNanos) return;
        if (horizontal > maxHorizontal) maxHorizontal = horizontal;
        if (deltaY > maxRise) maxRise = deltaY;
    }

    public synchronized boolean expired(long now) {
        return pending && now - startNanos > windowNanos;
    }

    public synchronized void reset() {
        pending = false;
        vx = vy = vz = 0D;
        maxHorizontal = 0D;
        maxRise = 0D;
        exempt = false;
    }
}
