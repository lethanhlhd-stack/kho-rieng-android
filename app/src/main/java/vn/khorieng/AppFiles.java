package vn.khorieng;

import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInstaller;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.BufferedInputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

final class AppFiles {
    private AppFiles() {}

    static java.io.File stageExport(Context context, ApplicationInfo app) throws IOException {
        boolean split = hasSplits(app);
        java.io.File staged = java.io.File.createTempFile("lich-export-", split ? ".apks" : ".apk",
            context.getCacheDir());
        try (OutputStream target = new java.io.FileOutputStream(staged)) {
            if (split) {
                try (ZipOutputStream zip = new ZipOutputStream(target)) {
                    addApk(zip, app.sourceDir, "base.apk");
                    for (int i = 0; i < app.splitSourceDirs.length; i++) {
                        addApk(zip, app.splitSourceDirs[i], "split_" + i + ".apk");
                    }
                }
            } else {
                try (InputStream apk = new FileInputStream(app.sourceDir)) {
                    copy(apk, target);
                }
            }
            return staged;
        } catch (IOException | SecurityException error) {
            staged.delete();
            throw error;
        }
    }

    static void saveExport(Context context, java.io.File staged, Uri destination) throws IOException {
        try (InputStream source = new FileInputStream(staged);
             OutputStream target = context.getContentResolver().openOutputStream(destination)) {
            if (target == null) throw new IOException("No output stream");
            copy(source, target);
        }
    }

    static boolean hasSplits(ApplicationInfo app) {
        return app.splitSourceDirs != null && app.splitSourceDirs.length > 0;
    }

    private static void addApk(ZipOutputStream zip, String path, String name) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        try (InputStream apk = new FileInputStream(path)) {
            copy(apk, zip);
        }
        zip.closeEntry();
    }

    static void install(Context context, Uri source) throws IOException {
        String fileName = displayName(context, source).toLowerCase(Locale.ROOT);
        boolean archive = fileName.endsWith(".apks") || fileName.endsWith(".zip");
        if (!fileName.endsWith(".apk") && !archive) {
            throw new IOException("Unsupported file extension");
        }
        installSession(context, session -> {
            try (InputStream raw = context.getContentResolver().openInputStream(source)) {
                if (raw == null) throw new IOException("No input stream");
                if (!archive) {
                    writeApk(session, "base.apk", raw);
                } else {
                    try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(raw))) {
                        int files = 0;
                        for (ZipEntry entry; (entry = zip.getNextEntry()) != null; zip.closeEntry()) {
                            if (!entry.isDirectory() && entry.getName().toLowerCase(Locale.ROOT).endsWith(".apk")) {
                                writeApk(session, "part_" + files++ + ".apk", zip);
                            }
                        }
                        if (files == 0) throw new IOException("Empty APK set");
                    }
                }
            }
        });
    }

    static void installPaths(Context context, String base, String[] splits) throws IOException {
        installSession(context, session -> {
            writePath(session, "base.apk", base);
            if (splits != null) {
                for (int i = 0; i < splits.length; i++) {
                    writePath(session, "split_" + i + ".apk", splits[i]);
                }
            }
        });
    }

    private static void writePath(PackageInstaller.Session session, String name, String path)
            throws IOException {
        try (InputStream stream = new FileInputStream(path)) {
            writeApk(session, name, stream);
        }
    }

    private interface SessionWriter {
        void write(PackageInstaller.Session session) throws IOException;
    }

    private static void installSession(Context context, SessionWriter writer) throws IOException {
        PackageInstaller installer = context.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams params =
            new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED);
        }
        int id = installer.createSession(params);
        boolean committed = false;
        try (PackageInstaller.Session session = installer.openSession(id)) {
            writer.write(session);
            Intent callback = new Intent(context, InstallResult.class)
                .setData(Uri.fromParts("lich-install", Integer.toString(id), null));
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (android.os.Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
            PendingIntent result = PendingIntent.getBroadcast(context, id, callback, flags);
            session.commit(result.getIntentSender());
            committed = true;
        } finally {
            if (!committed) installer.abandonSession(id);
        }
    }

    private static String displayName(Context context, Uri uri) throws IOException {
        try (Cursor row = context.getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (row != null && row.moveToFirst()) return row.getString(0);
        }
        throw new IOException("Unknown file name");
    }

    private static void writeApk(PackageInstaller.Session session, String name, InputStream stream)
            throws IOException {
        try (OutputStream apk = session.openWrite(name, 0, -1)) {
            copy(stream, apk);
            session.fsync(apk);
        }
    }

    private static void copy(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[64 * 1024];
        int count;
        while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
    }
}