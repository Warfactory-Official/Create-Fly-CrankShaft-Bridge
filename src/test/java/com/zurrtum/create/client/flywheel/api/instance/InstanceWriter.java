package com.zurrtum.create.client.flywheel.api.instance;

@FunctionalInterface
public interface InstanceWriter<I> {
    void write(long pointer, I instance);
}
