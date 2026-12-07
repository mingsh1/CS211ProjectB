package edu.cs211.androidworld;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;
import java.io.File;

/** Markor 2.10.9's published EXTRA_PATH directory launch contract. */
final class MarkorLauncher {
    static Intent intent(Context context, Uri tree, String runId) throws Exception {
        if (!runId.matches("aw_[a-f0-9]{16}")) throw new IllegalArgumentException("Invalid run identity.");
        if (!"com.android.externalstorage.documents".equals(tree.getAuthority())) throw new IllegalArgumentException("Local storage required.");
        String id = DocumentsContract.getTreeDocumentId(tree);
        if (!id.startsWith("primary:") || !id.endsWith("/AndroidWorldPhone")) {
            throw new IllegalArgumentException("Select AndroidWorldPhone on primary internal storage.");
        }
        String relative = id.substring("primary:".length());
        for (String name : relative.split("/", -1)) WorkloadSpec.validName(name);
        if (context.getPackageManager().getPackageInfo(WorkloadSpec.PACKAGE, 0).getLongVersionCode() != 146) {
            throw new IllegalStateException("This task adapter requires Markor versionCode 146 (2.10.9).");
        }
        File folder = new File(new File(Environment.getExternalStorageDirectory(), relative), runId);
        return new Intent().setClassName(WorkloadSpec.PACKAGE, "net.gsantner.markor.activity.MainActivity")
                .putExtra("EXTRA_PATH", folder)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
    }
}
