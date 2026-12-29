package com.riyadm.appset.system;

/** Runs in Shizuku's process, with shell rights. */
interface IShellService {
    /** Reserved by Shizuku: called when the service should go away. */
    void destroy() = 16777114;

    /** Runs one command and returns its exit code on the first line, then its output. */
    String run(in String[] command) = 1;
}
