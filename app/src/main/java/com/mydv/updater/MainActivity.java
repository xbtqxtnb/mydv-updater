package com.mydv.updater;

import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.FileProvider;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

public class MainActivity extends Activity {

    // ⚠️ 记得改成你自己的地址！
    private static final String VERSION_URL =
            "https://raw.githubusercontent.com/xbtqxtnb/mydv-updater/main/version.json";

    private TextView tvCurrent, tvStatus, tvLog;
    private Button btnCheck, btnDownload;

    private int latestVersionCode = -1;
    private String latestVersionName = "";
    private String latestApkUrl = "";
    private String latestLog = "";
    private boolean pendingInstall = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        tvCurrent = findViewById(R.id.tvCurrent);
        tvStatus = findViewById(R.id.tvStatus);
        tvLog = findViewById(R.id.tvLog);
        btnCheck = findViewById(R.id.btnCheck);
        btnDownload = findViewById(R.id.btnDownload);

        tvCurrent.setText("当前版本：" + getCurrentVersionName() + " (" + getCurrentVersionCode() + ")");

        btnCheck.setOnClickListener(v -> checkUpdate());
        btnDownload.setOnClickListener(v -> downloadAndInstall(latestApkUrl));

        btnCheck.requestFocus();
    }

    private int getCurrentVersionCode() {
        try {
            PackageInfo pi = getPackageManager().getPackageInfo(getPackageName(), 0);
            if (Build.VERSION.SDK_INT >= 28) {
                return (int) pi.getLongVersionCode();
            }
            return pi.versionCode;
        } catch (Exception e) {
            return 0;
        }
    }

    private String getCurrentVersionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Exception e) {
            return "?";
        }
    }

    private void checkUpdate() {
        btnCheck.setEnabled(false);
        btnDownload.setEnabled(false);
        tvStatus.setText("正在检查更新...");
        tvLog.setText("");

        new Thread(() -> {
            try {
                JSONObject json = new JSONObject(readUrl(VERSION_URL));
                latestVersionCode = json.optInt("versionCode", -1);
                latestVersionName = json.optString("versionName", "");
                latestApkUrl = json.optString("apkUrl", "");
                latestLog = json.optString("updateLog", "");
                boolean force = json.optBoolean("forceUpdate", false);

                int current = getCurrentVersionCode();

                runOnUiThread(() -> {
                    btnCheck.setEnabled(true);
                    tvLog.setText(latestLog.isEmpty() ? "无更新说明" : latestLog);

                    if (latestVersionCode > current) {
                        tvStatus.setText("发现新版本：" + latestVersionName
                                + " (" + latestVersionCode + ")"
                                + (force ? "，强制更新" : ""));
                        btnDownload.setEnabled(latestApkUrl.startsWith("http"));
                    } else {
                        tvStatus.setText("已是最新版本：" + latestVersionName
                                + " (" + latestVersionCode + ")");
                        btnDownload.setEnabled(false);
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    btnCheck.setEnabled(true);
                    tvStatus.setText("检查失败：" + e.getMessage());
                });
            }
        }).start();
    }

    private String readUrl(String urlStr) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("User-Agent", "myDV-Lite-Updater");

            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new Exception("HTTP " + code);
            }

            InputStream in = new BufferedInputStream(conn.getInputStream());
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            in.close();
            return new String(bos.toByteArray(), "UTF-8");
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void downloadAndInstall(String apkUrl) {
        if (apkUrl == null || !apkUrl.startsWith("http")) {
            tvStatus.setText("APK 地址无效");
            return;
        }

        btnCheck.setEnabled(false);
        btnDownload.setEnabled(false);
        tvStatus.setText("正在下载 APK...");

        new Thread(() -> {
            try {
                File apk = new File(getCacheDir(), "update.apk");
                if (apk.exists() && !apk.delete()) {
                    throw new Exception("无法删除旧文件");
                }

                HttpURLConnection conn = (HttpURLConnection) new URL(apkUrl).openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(30000);
                conn.setInstanceFollowRedirects(true);
                conn.setRequestProperty("User-Agent", "myDV-Lite-Updater");

                int code = conn.getResponseCode();
                if (code < 200 || code >= 300) {
                    throw new Exception("HTTP " + code);
                }

                InputStream in = new BufferedInputStream(conn.getInputStream());
                FileOutputStream out = new FileOutputStream(apk);

                byte[] buf = new byte[8192];
                int n;
                long total = 0;
                while ((n = in.read(buf)) != -1) {
                    out.write(buf, 0, n);
                    total += n;
                }

                out.close();
                in.close();
                conn.disconnect();

                if (total <= 0) {
                    throw new Exception("下载文件为空");
                }

                runOnUiThread(() -> {
                    btnCheck.setEnabled(true);
                    tvStatus.setText("下载完成，准备安装");
                    installApk(apk);
                });

            } catch (Exception e) {
                runOnUiThread(() -> {
                    btnCheck.setEnabled(true);
                    btnDownload.setEnabled(true);
                    tvStatus.setText("下载失败：" + e.getMessage());
                });
            }
        }).start();
    }

    private void installApk(File apk) {
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            pendingInstall = true;
            tvStatus.setText("请允许“安装未知应用”，返回后会自动安装");
            Intent i = new Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + getPackageName())
            );
            startActivity(i);
            return;
        }

        try {
            Uri uri = FileProvider.getUriForFile(
                    this,
                    getPackageName() + ".fileprovider",
                    apk
            );

            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, "application/vnd.android.package-archive");
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);

        } catch (Exception e) {
            tvStatus.setText("调起安装失败：" + e.getMessage());
            Toast.makeText(this, "调起安装失败", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (pendingInstall) {
            File apk = new File(getCacheDir(), "update.apk");
            boolean canInstall = Build.VERSION.SDK_INT < 26
                    || getPackageManager().canRequestPackageInstalls();

            if (apk.exists() && canInstall) {
                pendingInstall = false;
                installApk(apk);
            }
        }
    }
}
