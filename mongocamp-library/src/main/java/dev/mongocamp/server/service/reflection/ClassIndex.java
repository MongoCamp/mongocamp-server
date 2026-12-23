package dev.mongocamp.server.service.reflection;

import io.github.classgraph.ClassInfo;
import io.github.classgraph.ScanResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Names of all scanned classes with the names of all their superclasses and interfaces.
 * The native image can not scan a classpath, MongoCampFeature writes the index as resource while the image is built.
 * No static state: the class is used while the native image is built and at runtime.
 */
public final class ClassIndex {

    public static final String RESOURCE_NAME = "mongocamp-classes.txt";

    private final Map<String, Set<String>> superTypesByClassName;

    private ClassIndex(Map<String, Set<String>> superTypesByClassName) {
        this.superTypesByClassName = superTypesByClassName;
    }

    /** The scan needs enableExternalClasses(), otherwise super types outside of the classpath (e.g. of the JDK) are missing. */
    public static ClassIndex fromScanResult(ScanResult scanResult) {
        Map<String, Set<String>> index = new TreeMap<>();
        for (ClassInfo classInfo : scanResult.getAllClasses()) {
            if (!classInfo.isExternalClass()) {
                Set<String> superTypes = new TreeSet<>();
                superTypes.addAll(classInfo.getAllSuperclasses().getNames());
                superTypes.addAll(classInfo.getAllSuperinterfaces().getNames());
                index.put(classInfo.getName(), superTypes);
            }
        }
        return new ClassIndex(index);
    }

    /** One line per class: the class name followed by its super types, separated by tabs. */
    public String serialize() {
        StringBuilder builder = new StringBuilder();
        for (Map.Entry<String, Set<String>> entry : superTypesByClassName.entrySet()) {
            builder.append(entry.getKey());
            for (String superType : entry.getValue()) {
                builder.append('\t').append(superType);
            }
            builder.append('\n');
        }
        return builder.toString();
    }

    public static ClassIndex deserialize(String content) {
        Map<String, Set<String>> index = new TreeMap<>();
        for (String line : content.split("\n")) {
            if (!line.isEmpty()) {
                String[] names = line.split("\t");
                Set<String> superTypes = new TreeSet<>();
                for (int i = 1; i < names.length; i++) {
                    superTypes.add(names[i]);
                }
                index.put(names[0], superTypes);
            }
        }
        return new ClassIndex(index);
    }

    public boolean contains(String className) {
        return superTypesByClassName.containsKey(className);
    }

    public List<String> classNames() {
        return new ArrayList<>(superTypesByClassName.keySet());
    }

    /** All direct and indirect subclasses, implementing classes and sub interfaces, sorted by name. */
    public List<String> subTypesOf(String className) {
        List<String> subTypes = new ArrayList<>();
        for (Map.Entry<String, Set<String>> entry : superTypesByClassName.entrySet()) {
            if (entry.getValue().contains(className)) {
                subTypes.add(entry.getKey());
            }
        }
        return subTypes;
    }

}
