package vn.khorieng;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;
import android.widget.Toast;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

public final class InstallResult extends BroadcastReceiver {
    @Override
    @SuppressWarnings("deprecation")
    public void onReceive(Context context, Intent result) {
        int status = result.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirmation = result.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirmation != null) MainActivity.offerInstallConfirmation(confirmation);
        } else if (status == PackageInstaller.STATUS_SUCCESS) {
            String pkg = result.getStringExtra(PackageInstaller.EXTRA_PACKAGE_NAME);
            if (pkg != null) {
                SharedPreferences prefs = context.getSharedPreferences("installed", Context.MODE_PRIVATE);
                Set<String> packages = new HashSet<>(prefs.getStringSet("packages", Collections.emptySet()));
                packages.add(pkg);
                prefs.edit().putStringSet("packages", packages).apply();
            }
            MainActivity.installationChanged();
            Toast.makeText(context, "Đã cài ứng dụng", Toast.LENGTH_SHORT).show();
        } else if (status != PackageInstaller.STATUS_FAILURE_ABORTED) {
            String message = result.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
            android.util.Log.w("KhoRieng", "Install status " + status + ": " + message);
            Toast.makeText(context, "Android không cài được gói này", Toast.LENGTH_LONG).show();
        }
    }
}