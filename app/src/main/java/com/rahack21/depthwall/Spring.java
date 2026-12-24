package com.rahack21.depthwall;

/** Critically damped spring: smooth, no overshoot, and the same motion at any frame rate. */
final class Spring {
    float value, target;
    private float speed;

    void snap(float v) {
        value = target = v;
        speed = 0f;
    }

    void step(float dt, float omega) {
        float x = value - target;
        float k = speed + omega * x;
        float e = (float) Math.exp(-omega * dt);
        value = target + (x + k * dt) * e;
        speed = (speed - omega * k * dt) * e;
    }

    boolean settled(float eps) {
        return Math.abs(value - target) < eps && Math.abs(speed) < eps * 4f;
    }
}
