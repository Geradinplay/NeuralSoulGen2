package com.neuralsoul.avatar.animations.interfaces;

import com.neuralsoul.avatar.animations.generators.VTSIdleGenerator;

import java.util.Map;

public interface AnimationBehavior {
    public String getName();

    void play(VTSIdleGenerator idleGenerator);

    Map<String, Double> update(double time);

    long duration();


}
