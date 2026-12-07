package com.neuralsoul.avatar.animations.generators;

import com.neuralsoul.avatar.animations.IdleBehavior.DefaultIdleBehavior;
import com.neuralsoul.avatar.animations.interfaces.AnimationBehavior;
import com.neuralsoul.avatar.AvatarClient;

import java.util.*;

public class VTSIdleGenerator {

    private final AvatarClient client;
    private double time = 0;

    private final AnimationBehavior defaultBehavior = new DefaultIdleBehavior();
    private AnimationBehavior baseBehavior = defaultBehavior;

    private final List<OverlayEntry> overlays = new ArrayList<>();

    public VTSIdleGenerator(AvatarClient client) {
        this.client = client;
    }

    public AvatarClient getAvatarClient() {
        return client;
    }

    public synchronized Map<String, Double> getIdleOffsets(boolean includeBase) {
        time += 0.025;
        long now = System.currentTimeMillis();

        // базовая анимация
        Map<String, Double> result = includeBase ? new HashMap<>(baseBehavior.update(time)) : new HashMap<>();

        // обработка overlay
        Iterator<OverlayEntry> iterator = overlays.iterator();
        while (iterator.hasNext()) {
            OverlayEntry entry = iterator.next();

            if (now > entry.endTime) {
                // callback при окончании
                if (entry.onEnd != null) {
                    entry.onEnd.run();
                }
                iterator.remove();
                continue;
            }

            Map<String, Double> overlayValues = entry.behavior.update(time);

            // смешивание (additive с весом)
            for (Map.Entry<String, Double> e : overlayValues.entrySet()) {
                result.merge(e.getKey(), e.getValue() * entry.weight, Double::sum);
            }
        }

        return result;
    }

    // ---------------- BASE ----------------

    public synchronized void setBaseBehavior(AnimationBehavior behavior) {
        this.baseBehavior = behavior != null ? behavior : defaultBehavior;
    }

    public synchronized void resetBaseBehavior() {
        this.baseBehavior = defaultBehavior;
    }

    // ---------------- OVERLAY ----------------

    public synchronized void addOverlay(AnimationBehavior behavior, long durationMs) {
        addOverlay(behavior, durationMs, 1.0, null);
    }

    public synchronized void addOverlay(AnimationBehavior behavior, long durationMs, double weight) {
        addOverlay(behavior, durationMs, weight, null);
    }

    public synchronized void addOverlay(AnimationBehavior behavior, long durationMs, double weight, Runnable onEnd) {
        overlays.add(new OverlayEntry(
                behavior,
                System.currentTimeMillis() + durationMs,
                weight,
                onEnd
        ));
    }

    public synchronized void clearOverlays() {
        overlays.clear();
    }

    // ---------------- INTERNAL ----------------

    private static class OverlayEntry {
        AnimationBehavior behavior;
        long endTime;
        double weight;
        Runnable onEnd;

        OverlayEntry(AnimationBehavior behavior, long endTime, double weight, Runnable onEnd) {
            this.behavior = behavior;
            this.endTime = endTime;
            this.weight = weight;
            this.onEnd = onEnd;
        }
    }
}