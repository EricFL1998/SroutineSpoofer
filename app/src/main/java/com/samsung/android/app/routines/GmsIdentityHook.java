package com.samsung.android.app.routines;

import android.app.Application;
import android.app.Instrumentation;
import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Base64;
import android.util.Log;

import io.github.libxposed.api.XposedModule;

import java.io.ByteArrayInputStream;
import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ForkJoinPool;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public final class GmsIdentityHook extends XposedModule {
    private static final String TAG = "RoutinesSpoof";
    private static final String GMS_PACKAGE = "com.google.android.gms";
    // The wearable data layer and the app key handshake live in these processes, not in GMS.
    private static final java.util.Set<String> HOOK_PACKAGES = java.util.Set.of(
        GMS_PACKAGE,
        "com.google.android.wearable.app.cn",
        "com.google.android.wearable.app");
    private static final String TARGET_PACKAGE = "com.samsung.android.app.routines";
    private static final String EXPECTED_SHA1 = "9ca5170f381919dfe0446fcdab18b19a143b3163";
    private static final Uri TRANSPORT_URI = Uri.parse("content://com.samsung.android.app.routines.transport");
    private static final long REPORT_THROTTLE_MS = 10_000L;

    // Samsung release certificate from stock com.samsung.android.app.routines 5.1.03.1
    // SHA-256: 34df0e7a9f1cf1892e45c056b4973cd81ccf148a4050d11aea4ac5a65f900a42
    private static final String SAMSUNG_CERT_B64 =
        "MIIE1DCCA7ygAwIBAgIJANIJlaecDarWMA0GCSqGSIb3DQEBBQUAMIGiMQswCQYDVQQGEwJLUjEUMBIG" +
        "A1UECBMLU291dGggS29yZWExEzARBgNVBAcTClN1d29uIENpdHkxHDAaBgNVBAoTE1NhbXN1bmcgQ29y" +
        "cG9yYXRpb24xDDAKBgNVBAsTA0RNQzEVMBMGA1UEAxMMU2Ftc3VuZyBDZXJ0MSUwIwYJKoZIhvcNAQkB" +
        "FhZhbmRyb2lkLm9zQHNhbXN1bmcuY29tMB4XDTExMDYyMjEyMjUxMloXDTM4MTEwNzEyMjUxMlowgaIx" +
        "CzAJBgNVBAYTAktSMRQwEgYDVQQIEwtTb3V0aCBLb3JlYTETMBEGA1UEBxMKU3V3b24gQ2l0eTEcMBoG" +
        "A1UEChMTU2Ftc3VuZyBDb3Jwb3JhdGlvbjEMMAoGA1UECxMDRE1DMRUwEwYDVQQDEwxTYW1zdW5nIENl" +
        "cnQxJTAjBgkqhkiG9w0BCQEWFmFuZHJvaWQub3NAc2Ftc3VuZy5jb20wggEgMA0GCSqGSIb3DQEBAQUA" +
        "A4IBDQAwggEIAoIBAQDJhjhKPh8vsgZnDnjvIyIVwNJvRaInKNuZpE2hHDWsM6cf4HHEotaCWptMiLMz" +
        "7ZbzxebGZtYPPulMSQiFq8+NxmD3B6q8d+rT4tDYrugQjBXNJg8uhQQsKNLyktqjxtoMe/I5HbeEGq3o" +
        "/fDJ0N7893Ek5tLeCp4NLadGw2cOT/zchbcBu0dEhhuW/3MR2jYDxaEDNuVf+jS0NT7tyF9RAV4VGMZ+" +
        "MJ45+HY5/xeBB/EJzRhBGmB38mlktuY/inC5YZ2wQwajI8Gh0jr4Z+GfFPVw/+Vz0OOgwrMGMqrsMXM4" +
        "CZS+HjQeOpC9LkthVIH0bbOeqDgWRI7DX+sXNcHzAgEDo4IBCzCCAQcwHQYDVR0OBBYEFJMsOvcLYnoM" +
        "dhC1oOdCfWz66j8eMIHXBgNVHSMEgc8wgcyAFJMsOvcLYnoMdhC1oOdCfWz66j8eoYGopIGlMIGiMQsw" +
        "CQYDVQQGEwJLUjEUMBIGA1UECBMLU291dGggS29yZWExEzARBgNVBAcTClN1d29uIENpdHkxHDAaBgNV" +
        "BAoTE1NhbXN1bmcgQ29ycG9yYXRpb24xDDAKBgNVBAsTA0RNQzEVMBMGA1UEAxMMU2Ftc3VuZyBDZXJ0" +
        "MSUwIwYJKoZIhvcNAQkBFhZhbmRyb2lkLm9zQHNhbXN1bmcuY29tggkA0gmVp5wNqtYwDAYDVR0TBAUw" +
        "AwEB/zANBgkqhkiG9w0BAQUFAAOCAQEAMpYB/kDgNqSobMXUndjBtUFZmOcmN1OLDUMDaaxRUw9jqs6M" +
        "AZoaZmFqLxuyxfq9bzEyYfOA40cWI/BT2ePFP1/W0ZZdewAOTcJEwbJ+L+mjI/8Hf1LEZ16GJHqoARhx" +
        "N+MMm78BxWekKZ20vwslt9cQenuB7hAvcv9HlQFk4mdS4RTEL4udKkLnMIiX7GQOoZJO0Tq76dEgkSti" +
        "9JJkk6htuUwLRvRMYWHVjC9kgWSJDFEt+yjULIVb9HDb7i2raWDK0E6B9xUl3tRs3Q81n5nEYNufAH2W" +
        "zoO0shisLYLEjxJgjUaXM/BaM3VZRmnMv4pJVUTWxXAek2nAjIEBWA==";

    private String processName = "";
    private byte[] samsungCertDer;
    private byte[] samsungCertSha256;
    private Signature samsungSignature;
    private PublicKey samsungPublicKey;
    private volatile Context gmsContext;
    private final AtomicBoolean selfCheckScheduled = new AtomicBoolean();
    private final AtomicLong lastReportAt = new AtomicLong();

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        processName = param.getProcessName();
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        if (!param.isFirstPackage()) return;
        if (!HOOK_PACKAGES.contains(param.getPackageName())) return;
        if (!initSamsungCert()) return;

        ClassLoader loader = param.getClassLoader();
        int hooked = 0;
        hooked += hookApplicationPackageManager(loader);
        hooked += hookIPackageManagerProxy(loader);
        hooked += hookPackageManagerArchive(loader);
        hookGmsApplicationStartup();
        Log.i(TAG, "installed " + hooked + " hooks in " + processName);
    }

    private void hookGmsApplicationStartup() {
        try {
            Method create = Instrumentation.class.getMethod("callApplicationOnCreate", Application.class);
            hook(create).intercept(chain -> {
                Object result = chain.proceed();
                Object arg = chain.getArg(0);
                if (arg instanceof Application app && HOOK_PACKAGES.contains(app.getPackageName())) {
                    gmsContext = app.getApplicationContext();
                    if (selfCheckScheduled.compareAndSet(false, true)) {
                        ForkJoinPool.commonPool().execute(() -> verifyAndReport(app.getApplicationContext(), "startup"));
                    }
                }
                return result;
            });
        } catch (Throwable t) {
            Log.w(TAG, "failed hooking GMS startup self-check in " + processName, t);
        }
    }

    @SuppressWarnings("deprecation")
    private void verifyAndReport(Context context, String via) {
        if (context == null) return;
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(TARGET_PACKAGE, PackageManager.GET_SIGNATURES);
            String sha1 = "";
            if (info != null && info.signatures != null && info.signatures.length > 0) {
                byte[] digest = MessageDigest.getInstance("SHA-1").digest(info.signatures[0].toByteArray());
                StringBuilder hex = new StringBuilder(digest.length * 2);
                for (byte b : digest) {
                    hex.append(Character.forDigit((b >>> 4) & 15, 16));
                    hex.append(Character.forDigit(b & 15, 16));
                }
                sha1 = hex.toString();
            }
            boolean verified = EXPECTED_SHA1.equals(sha1);
            reportSpoof(context, verified, sha1, via);
        } catch (Throwable ignored) {
        }
    }

    private void reportSpoof(Context context, boolean verified, String sha1, String via) {
        if (context == null) return;
        long now = SystemClock.elapsedRealtime();
        long prev = lastReportAt.get();
        if (prev > 0 && now - prev < REPORT_THROTTLE_MS) return;
        if (!lastReportAt.compareAndSet(prev, now)) return;
        ForkJoinPool.commonPool().execute(() -> {
            try {
                Bundle extras = new Bundle();
                extras.putBoolean("verified", verified);
                extras.putString("sha1", sha1);
                extras.putString("process", processName);
                extras.putString("via", via);
                context.getContentResolver().call(TRANSPORT_URI, "spoof_report", null, extras);
            } catch (Throwable ignored) {
            }
        });
    }

    private boolean initSamsungCert() {
        try {
            samsungCertDer = Base64.decode(SAMSUNG_CERT_B64, Base64.DEFAULT);
            samsungCertSha256 = MessageDigest.getInstance("SHA-256").digest(samsungCertDer);
            samsungSignature = new Signature(samsungCertDer);
            X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(samsungCertDer));
            samsungPublicKey = cert.getPublicKey();
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "failed to decode embedded Samsung cert", t);
            return false;
        }
    }

    private int hookApplicationPackageManager(ClassLoader loader) {
        int count = 0;
        try {
            Class<?> apm = Class.forName("android.app.ApplicationPackageManager", false, loader);
            for (Method method : apm.getDeclaredMethods()) {
                String name = method.getName();
                if ("getPackageInfo".equals(name) || "getPackageInfoAsUser".equals(name)) {
                    hook(method).intercept(chain -> {
                        Object result = chain.proceed();
                        if (result instanceof PackageInfo info) {
                            patchPackageInfo(info, "APM." + name);
                        }
                        return result;
                    });
                    count++;
                } else if ("getInstalledPackages".equals(name) || "getInstalledPackagesAsUser".equals(name)) {
                    hook(method).intercept(chain -> {
                        Object result = chain.proceed();
                        if (result instanceof List<?> list) {
                            patchPackageInfoList(list, "APM." + name);
                        }
                        return result;
                    });
                    count++;
                } else if ("hasSigningCertificate".equals(name)) {
                    hook(method).intercept(chain -> {
                        Boolean spoofed = interceptHasSigningCertificate(chain.getThisObject(), chain.getArgs());
                        if (spoofed != null) return spoofed;
                        return chain.proceed();
                    });
                    count++;
                } else if ("checkSignatures".equals(name)) {
                    hook(method).intercept(chain -> {
                        Integer spoofed = interceptCheckSignatures(chain.getThisObject(), chain.getArgs());
                        if (spoofed != null) return spoofed;
                        return chain.proceed();
                    });
                    count++;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "failed hooking ApplicationPackageManager in " + processName, t);
        }
        return count;
    }

    private int hookIPackageManagerProxy(ClassLoader loader) {
        int count = 0;
        try {
            Class<?> proxy = Class.forName("android.content.pm.IPackageManager$Stub$Proxy", false, loader);
            for (Method method : proxy.getDeclaredMethods()) {
                String name = method.getName();
                if ("getPackageInfo".equals(name)) {
                    hook(method).intercept(chain -> {
                        Object result = chain.proceed();
                        if (result instanceof PackageInfo info) {
                            patchPackageInfo(info, "IPM.getPackageInfo");
                        }
                        return result;
                    });
                    count++;
                } else if ("getInstalledPackages".equals(name)) {
                    hook(method).intercept(chain -> {
                        Object result = chain.proceed();
                        patchParceledListSlice(result, "IPM.getInstalledPackages");
                        return result;
                    });
                    count++;
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "failed hooking IPackageManager$Stub$Proxy in " + processName, t);
        }
        return count;
    }

    private int hookPackageManagerArchive(ClassLoader loader) {
        int count = 0;
        try {
            for (Method method : PackageManager.class.getDeclaredMethods()) {
                if (!"getPackageArchiveInfo".equals(method.getName())) continue;
                hook(method).intercept(chain -> {
                    Object result = chain.proceed();
                    if (result instanceof PackageInfo info) {
                        patchPackageInfo(info, "PM.getPackageArchiveInfo");
                    }
                    return result;
                });
                count++;
            }
        } catch (Throwable t) {
            Log.w(TAG, "failed hooking PackageManager.getPackageArchiveInfo in " + processName, t);
        }
        return count;
    }

    private void patchPackageInfoList(List<?> list, String via) {
        for (Object item : list) {
            if (item instanceof PackageInfo info && TARGET_PACKAGE.equals(info.packageName)) {
                patchPackageInfo(info, via);
            }
        }
    }

    private void patchParceledListSlice(Object slice, String via) {
        if (slice == null) return;
        try {
            Method getList = slice.getClass().getMethod("getList");
            Object list = getList.invoke(slice);
            if (list instanceof List<?> items) {
                patchPackageInfoList(items, via);
            }
        } catch (Throwable ignored) {
        }
    }

    @SuppressWarnings("deprecation")
    private void patchPackageInfo(PackageInfo info, String via) {
        if (!TARGET_PACKAGE.equals(info.packageName)) return;
        boolean patchedLegacy = false;
        boolean patchedSigningInfo = false;
        if (info.signatures != null) {
            info.signatures = new Signature[]{samsungSignature};
            patchedLegacy = true;
        }
        if (info.signingInfo != null) {
            SigningInfo forged = buildSigningInfo();
            if (forged != null) {
                info.signingInfo = forged;
                patchedSigningInfo = true;
            }
        }
        if (patchedLegacy || patchedSigningInfo) {
            Log.i(TAG, "spoofed " + TARGET_PACKAGE + " via " + via + " in " + processName
                + " (legacy=" + patchedLegacy + ", signingInfo=" + patchedSigningInfo + ")");
            Context ctx = gmsContext;
            if (ctx != null) reportSpoof(ctx, true, EXPECTED_SHA1, via);
        }
    }

    private SigningInfo buildSigningInfo() {
        if (Build.VERSION.SDK_INT >= 35) {
            try {
                return new SigningInfo(
                    SigningInfo.VERSION_SIGNING_BLOCK_V3,
                    Collections.singletonList(samsungSignature),
                    Collections.singletonList(samsungPublicKey),
                    null
                );
            } catch (Throwable t) {
                Log.w(TAG, "public SigningInfo ctor failed, trying SigningDetails fallback", t);
            }
        }
        try {
            Class<?> detailsClass = Class.forName("android.content.pm.SigningDetails");
            Constructor<?> detailsCtor = detailsClass.getDeclaredConstructor(Signature[].class, int.class);
            detailsCtor.setAccessible(true);
            Object details = detailsCtor.newInstance(new Signature[]{samsungSignature}, 3);
            Constructor<SigningInfo> infoCtor = SigningInfo.class.getDeclaredConstructor(detailsClass);
            infoCtor.setAccessible(true);
            return infoCtor.newInstance(details);
        } catch (Throwable t) {
            Log.e(TAG, "failed to construct SigningInfo", t);
            return null;
        }
    }

    private Boolean interceptHasSigningCertificate(Object receiver, List<Object> args) {
        if (args == null || args.size() != 3) return null;
        if (!(args.get(1) instanceof byte[] cert) || !(args.get(2) instanceof Integer type)) return null;
        boolean matchesTarget = false;
        if (args.get(0) instanceof String pkg) {
            matchesTarget = TARGET_PACKAGE.equals(pkg);
        } else if (args.get(0) instanceof Integer uid && receiver instanceof PackageManager pm) {
            matchesTarget = uidContainsTarget(pm, uid);
        }
        if (!matchesTarget) return null;

        boolean matched;
        if (type == PackageManager.CERT_INPUT_RAW_X509) {
            matched = Arrays.equals(cert, samsungCertDer);
        } else if (type == PackageManager.CERT_INPUT_SHA256) {
            matched = Arrays.equals(cert, samsungCertSha256);
        } else {
            return null;
        }
        Log.i(TAG, "spoofed hasSigningCertificate(type=" + type + ")=" + matched + " in " + processName);
        return matched;
    }

    private Integer interceptCheckSignatures(Object receiver, List<Object> args) {
        if (args == null || args.size() != 2 || !(receiver instanceof PackageManager pm)) return null;
        String otherPkg = null;
        if (args.get(0) instanceof String p1 && args.get(1) instanceof String p2) {
            if (TARGET_PACKAGE.equals(p1) && TARGET_PACKAGE.equals(p2)) return PackageManager.SIGNATURE_MATCH;
            if (TARGET_PACKAGE.equals(p1)) otherPkg = p2;
            else if (TARGET_PACKAGE.equals(p2)) otherPkg = p1;
            else return null;
        } else if (args.get(0) instanceof Integer u1 && args.get(1) instanceof Integer u2) {
            boolean t1 = uidContainsTarget(pm, u1);
            boolean t2 = uidContainsTarget(pm, u2);
            if (!t1 && !t2) return null;
            if (t1 && t2) return PackageManager.SIGNATURE_MATCH;
            String[] pkgs = pm.getPackagesForUid(t1 ? u2 : u1);
            if (pkgs == null || pkgs.length == 0) return null;
            otherPkg = pkgs[0];
        } else {
            return null;
        }
        try {
            PackageInfo other = pm.getPackageInfo(otherPkg, PackageManager.GET_SIGNING_CERTIFICATES);
            if (other != null && other.signingInfo != null) {
                Signature[] signers = other.signingInfo.getApkContentsSigners();
                if (signers != null) {
                    MessageDigest sha = MessageDigest.getInstance("SHA-256");
                    for (Signature s : signers) {
                        if (Arrays.equals(sha.digest(s.toByteArray()), samsungCertSha256)) {
                            Log.i(TAG, "spoofed checkSignatures with " + otherPkg + " -> MATCH in " + processName);
                            return PackageManager.SIGNATURE_MATCH;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private boolean uidContainsTarget(PackageManager pm, int uid) {
        try {
            String[] pkgs = pm.getPackagesForUid(uid);
            if (pkgs == null) return false;
            for (String p : pkgs) {
                if (TARGET_PACKAGE.equals(p)) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }
}
