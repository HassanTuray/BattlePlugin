package com.hfturay.battleplugin.domainservice.kaleidoscope;

/** What one colour does while it is up. One is made each time its colour comes round. */
interface Stage {
    /** The colour has just come up. */
    default void start() { }

    /** Every tick of the colour, `tick` counting from 0. */
    void tick(int tick);

    /** The colour is over, or the domain is ending: remove what it made. */
    default void end() { }
}
