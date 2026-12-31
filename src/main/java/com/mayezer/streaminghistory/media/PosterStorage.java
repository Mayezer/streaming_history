package com.mayezer.streaminghistory.media;

import java.io.IOException;

/** Content-addressed bytes; associations and permissions belong to the media service. */
public interface PosterStorage {
    void put(String checksum, byte[] bytes) throws IOException;
    byte[] read(String checksum) throws IOException;
    void delete(String checksum) throws IOException;
}
