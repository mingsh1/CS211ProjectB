package edu.cs211.androidworld;

import java.io.*;

final class BoundedIo {
    static byte[] read(InputStream input, int maximum) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = input.read(buffer)) != -1) {
            if (output.size() + count > maximum) throw new IOException("Input exceeds size limit.");
            output.write(buffer, 0, count);
        }
        return output.toByteArray();
    }
}
