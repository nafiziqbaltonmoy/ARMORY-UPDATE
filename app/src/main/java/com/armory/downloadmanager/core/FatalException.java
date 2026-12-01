package com.armory.downloadmanager.core;

import java.io.IOException;

/** An error that retrying will not fix. */
public class FatalException extends IOException {
    public FatalException(String message) {
        super(message);
    }
}
