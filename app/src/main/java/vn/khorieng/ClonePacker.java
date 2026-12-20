package vn.khorieng;

import com.reandroid.apk.ApkModule;
import com.reandroid.archive.InputSource;
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock;
import com.reandroid.arsc.chunk.xml.ResXmlAttribute;
import com.reandroid.arsc.chunk.xml.ResXmlElement;
import com.reandroid.arsc.value.ValueType;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;

final class ClonePacker {
    static final String VAULT_CATEGORY = "vn.khorieng.category.COPY";
    private ClonePacker() {}

    static void pack(File source, File output, String newName) throws IOException {
        try (ApkModule apk = ApkModule.loadApkFile(source)) {
            apk.setLoadDefaultFramework(false);
            String oldName = apk.getPackageName();
            AndroidManifestBlock manifest = apk.getAndroidManifest();
            if (oldName == null || manifest == null) throw new IOException("Missing APK identity");
            for (InputSource entry : new ArrayList<>(apk.listInputSources())) {
                String path = entry.getAlias();
                String upper = path.toUpperCase(Locale.ROOT);
                if (upper.startsWith("META-INF/") && (upper.endsWith(".SF") || upper.endsWith(".RSA")
                        || upper.endsWith(".DSA") || upper.endsWith(".EC") || upper.equals("META-INF/MANIFEST.MF"))) {
                    apk.removeInputSource(path);
                }
            }
            Set<String> permissions = new HashSet<>();
            ArrayList<ResXmlElement> notificationPermissions = new ArrayList<>();
            for (Iterator<?> elements = manifest.recursiveElements(); elements.hasNext();) {
                ResXmlElement element = (ResXmlElement) elements.next();
                String tag = element.getName();
                if (tag.startsWith("uses-permission")) {
                    for (Iterator<ResXmlAttribute> attributes = element.getAttributes(); attributes.hasNext();) {
                        ResXmlAttribute attribute = attributes.next();
                        if ("name".equals(attribute.getName()) && "android.permission.POST_NOTIFICATIONS"
                                .equals(attribute.getValueAsString())) {
                            notificationPermissions.add(element);
                            break;
                        }
                    }
                }
                if (!"permission".equals(tag)) continue;
                for (Iterator<ResXmlAttribute> attributes = element.getAttributes(); attributes.hasNext();) {
                    ResXmlAttribute attribute = attributes.next();
                    if ("name".equals(attribute.getName()) && attribute.getValueType() == ValueType.STRING) {
                        String name = attribute.getValueAsString();
                        if (name != null && name.startsWith(oldName + ".")) permissions.add(name);
                    }
                }
            }
            for (ResXmlElement permission : notificationPermissions) permission.removeSelf();
            for (Iterator<?> elements = manifest.recursiveElements(); elements.hasNext();) {
                ResXmlElement element = (ResXmlElement) elements.next();
                for (Iterator<ResXmlAttribute> attributes = element.getAttributes(); attributes.hasNext();) {
                    ResXmlAttribute attribute = attributes.next();
                    if (attribute.getValueType() != ValueType.STRING) continue;
                    String key = attribute.getName();
                    String value = attribute.getValueAsString();
                    if (value == null || value.isEmpty()) continue;
                    if ("provider".equals(element.getName()) && "authorities".equals(key)) {
                        String[] authorities = value.split(";");
                        for (int i = 0; i < authorities.length; i++) {
                            String authority = authorities[i];
                            authorities[i] = authority.startsWith(oldName + ".")
                                ? newName + authority.substring(oldName.length())
                                : newName + "." + authority;
                        }
                        attribute.setValueAsString(String.join(";", authorities));
                    } else if ("category".equals(element.getName()) && "name".equals(key)
                            && "android.intent.category.LAUNCHER".equals(value)) {
                        attribute.setValueAsString(VAULT_CATEGORY);
                    } else if (componentClass(element.getName(), key)) {
                        if (value.startsWith(".")) attribute.setValueAsString(oldName + value);
                        else if (value.indexOf('.') < 0) attribute.setValueAsString(oldName + "." + value);
                    } else if (("name".equals(key) || "permission".equals(key) || "readPermission".equals(key)
                                || "writePermission".equals(key)) && permissions.contains(value)) {
                        attribute.setValueAsString(newName + value.substring(oldName.length()));
                    } else if (("process".equals(key) || "taskAffinity".equals(key))
                            && (value.equals(oldName) || value.startsWith(oldName + "."))) {
                        attribute.setValueAsString(newName + value.substring(oldName.length()));
                    }
                }
            }
            ResXmlElement root = manifest.getManifestElement();
            if (root.getAttributeCount() > 0) {
                for (Iterator<ResXmlAttribute> attributes = root.getAttributes(); attributes.hasNext();) {
                    if ("sharedUserId".equals(attributes.next().getName())) {
                        throw new IOException("Shared-user apps cannot be cloned");
                    }
                }
            }
            apk.setPackageName(newName);
            apk.getAndroidManifest().setExtractNativeLibs(true);
            apk.refreshManifest();
            apk.writeApk(output);
        }
    }

    private static boolean componentClass(String element, String attribute) {
        if ("targetActivity".equals(attribute) || "parentActivityName".equals(attribute)
                || "appComponentFactory".equals(attribute) || "backupAgent".equals(attribute)) return true;
        if (!"name".equals(attribute)) return false;
        return "application".equals(element) || "activity".equals(element) || "activity-alias".equals(element)
            || "service".equals(element) || "receiver".equals(element) || "provider".equals(element)
            || "instrumentation".equals(element);
    }
}