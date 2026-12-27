package com.rte.server.py;

/** A Python callable value (lambda / function object). Arguments are positional. */
@FunctionalInterface
public interface PyFn {
    Object call(Object... args);
}
