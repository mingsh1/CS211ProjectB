package edu.cs211.androidworld;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Only creates and modifies a newly allocated, owned run directory in a user-granted tree. */
public final class DocumentWorkspace {
    private final ContentResolver resolver;
    private final Uri tree;
    public final Uri runDirectory;
    public final String runId;
    private static final String OWNER = ".androidworld-owner.txt";
    private static final int MAX_BYTES = 1024 * 1024;

    public DocumentWorkspace(Context context, Uri tree, String runId, boolean create) throws IOException {
        this.resolver = context.getContentResolver();
        this.tree = tree;
        this.runId = WorkloadSpec.validName(runId);
        if (!runId.matches("aw_[a-f0-9]{16}")) throw new IOException("Invalid run identity.");
        Uri root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
        Uri existing = find(root, runId);
        if (create) {
            if (existing != null) throw new IOException("Run directory already exists; refusing overwrite.");
            runDirectory = create(root, runId, DocumentsContract.Document.MIME_TYPE_DIR);
            write(create(runDirectory, OWNER, "text/plain"), runId);
        } else {
            if (existing == null) throw new IOException("Run directory is missing.");
            runDirectory = existing;
            verifyOwner();
        }
    }

    private Uri create(Uri parent, String name, String mime) throws IOException {
        Uri result = DocumentsContract.createDocument(resolver, parent, mime, WorkloadSpec.validName(name));
        if (result == null) throw new IOException("Document provider could not create the requested name.");
        if (!name.equals(displayName(result))) {
            throw new IOException("Document provider changed the requested test name: " + name);
        }
        return result;
    }

    private String displayName(Uri uri) throws IOException {
        try (Cursor cursor = resolver.query(uri, new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) return cursor.getString(0);
        }
        throw new IOException("Cannot read document metadata.");
    }

    private Uri find(Uri parent, String name) throws IOException {
        WorkloadSpec.validName(name);
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(parent));
        try (Cursor cursor = resolver.query(children, new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
            if (cursor == null) throw new IOException("Cannot list the selected directory.");
            while (cursor.moveToNext()) if (name.equals(cursor.getString(1))) {
                return DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0));
            }
        }
        return null;
    }

    private void write(Uri document, String content) throws IOException {
        try (OutputStream stream = resolver.openOutputStream(document, "wt")) {
            if (stream == null) throw new IOException("Cannot write test document.");
            stream.write(content.getBytes(StandardCharsets.UTF_8));
        }
    }

    private String read(Uri document) throws IOException {
        try (InputStream stream = resolver.openInputStream(document)) {
            if (stream == null) throw new IOException("Cannot read test document.");
            byte[] data = BoundedIo.read(stream, MAX_BYTES);
            return new String(data, StandardCharsets.UTF_8);
        }
    }

    public void prepare(WorkloadSpec spec) throws IOException {
        verifyOwner();
        for (Map.Entry<String, String> entry : spec.initial.entrySet()) {
            String[] parts = entry.getKey().split("/", -1);
            Uri parent = runDirectory;
            for (int i = 0; i < parts.length - 1; i++) {
                Uri child = find(parent, parts[i]);
                parent = child == null ? create(parent, parts[i], DocumentsContract.Document.MIME_TYPE_DIR) : child;
            }
            if (find(parent, parts[parts.length - 1]) != null) throw new IOException("Fixture already exists.");
            write(create(parent, parts[parts.length - 1], "text/plain"), entry.getValue());
        }
        if (!snapshot().equals(spec.initial)) throw new IOException("Fixture read-back verification failed.");
    }

    public Map<String, String> snapshot() throws IOException {
        verifyOwner();
        Map<String, String> files = new TreeMap<>();
        collect(runDirectory, "", files, 0);
        return files;
    }

    private void collect(Uri directory, String prefix, Map<String, String> files, int depth) throws IOException {
        if (depth > 8) throw new IOException("Unexpected directory depth.");
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getDocumentId(directory));
        try (Cursor cursor = resolver.query(children, new String[]{DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE}, null, null, null)) {
            if (cursor == null) throw new IOException("Cannot list test results.");
            int count = 0;
            while (cursor.moveToNext()) {
                if (++count > 100 || files.size() > 100) throw new IOException("Unexpected number of test documents.");
                String name = WorkloadSpec.validName(cursor.getString(1));
                if (depth == 0 && name.equals(OWNER)) continue;
                Uri uri = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0));
                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(cursor.getString(2))) {
                    collect(uri, prefix + name + "/", files, depth + 1);
                } else if (files.put(prefix + name, read(uri)) != null) {
                    throw new IOException("Duplicate test document name.");
                }
            }
        }
    }

    private void verifyOwner() throws IOException {
        Uri marker = find(runDirectory, OWNER);
        if (marker == null || !runId.equals(read(marker))) throw new IOException("Run ownership marker missing or changed.");
    }

    public void cleanup() throws IOException {
        verifyOwner();
        if (!DocumentsContract.deleteDocument(resolver, runDirectory)) throw new IOException("Test directory could not be removed.");
    }
}
