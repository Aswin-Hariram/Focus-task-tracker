package com.productivity.core.port;

import java.io.IOException;

/**
 * Port for archiving generated exports into the user's configured workspace folder.
 */
public interface ExportArchivePort {
    void saveExport(String filename, byte[] content) throws IOException;
}
