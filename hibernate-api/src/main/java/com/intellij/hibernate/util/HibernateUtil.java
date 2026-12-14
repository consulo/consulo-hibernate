package com.intellij.hibernate.util;

import com.intellij.hibernate.model.HibernateConstants;
import com.intellij.hibernate.model.HibernatePropertiesConstants;
import com.intellij.hibernate.model.xml.config.Mapping;
import com.intellij.hibernate.model.xml.config.Property;
import com.intellij.hibernate.model.xml.config.SessionFactory;
import com.intellij.hibernate.model.xml.mapping.*;
import com.intellij.jam.model.util.JamCommonUtil;
import com.intellij.java.language.psi.PsiClass;
import com.intellij.javaee.JavaeeUtil;
import consulo.annotation.access.RequiredReadAction;
import consulo.language.editor.completion.lookup.LookupElement;
import consulo.language.psi.PsiElement;
import consulo.language.psi.PsiFile;
import consulo.language.psi.PsiManager;
import consulo.language.psi.PsiReference;
import consulo.module.Module;
import consulo.util.collection.ContainerUtil;
import consulo.util.lang.Comparing;
import consulo.util.lang.StringUtil;
import consulo.virtualFileSystem.VirtualFile;
import consulo.virtualFileSystem.archive.ArchiveVfsUtil;
import consulo.xml.dom.GenericValue;
import consulo.xml.language.psi.XmlFile;
import gnu.trove.THashMap;
import jakarta.annotation.Nullable;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * @author Gregory.Shrago
 */
public class HibernateUtil {
    private HibernateUtil() {
    }

    public static String getFullPropertyName(String hibernateProperty) {
        return hibernateProperty.startsWith(HibernatePropertiesConstants.HIBERNATE_PREFIX) ?
            hibernateProperty : HibernatePropertiesConstants.HIBERNATE_PREFIX + hibernateProperty;
    }

    public static boolean isHibernateConfig(XmlFile file, Module module) {
        return JavaeeUtil.checkXmlType(file, HibernateConstants.CFG_XML_ROOT_TAG, HibernateConstants.HIBERNATE_CONFIGURATION_3_0);
    }

    public static boolean isHibernateMapping(XmlFile file, Module module) {
        return JavaeeUtil.checkXmlType(file, HibernateConstants.HBM_XML_ROOT_TAG, HibernateConstants.HIBERNATE_MAPPING_3_0);
    }

    public static <V, T extends Collection<V>> T getDomMappings(
        SessionFactory sessionFactory,
        Class<V> mappingClass,
        T result
    ) {
        for (Mapping mapping : sessionFactory.getMappings()) {
            PsiFile psiFile;
            if ((psiFile = mapping.getResource().getValue()) != null
                || (psiFile = mapping.getFile().getValue()) != null) {
                ContainerUtil.addIfNotNull(result, JamCommonUtil.getRootElement(psiFile, mappingClass, sessionFactory.getModule()));
            }
            else if ((psiFile = mapping.getJar().getValue()) != null) {
                PsiManager psiManager = psiFile.getManager();
                Module module = sessionFactory.getModule();
                processFilesInJar(
                    psiFile.getVirtualFile(),
                    virtualFile -> {
                        PsiFile aFile = psiManager.findFile(virtualFile);
                        ContainerUtil.addIfNotNull(result, JamCommonUtil.getRootElement(aFile, mappingClass, module));
                        return true;
                    }
                );
            }
        }
        return result;
    }

    private static void processFilesInJar(VirtualFile virtualFile, final Predicate<VirtualFile> processor) {
        VirtualFile jarFile = ArchiveVfsUtil.getArchiveRootForLocalFile(virtualFile);
        class Visitor {
            boolean accept(VirtualFile file) {
                if (file.isDirectory()) {
                    for (VirtualFile child : file.getChildren()) {
                        if (!accept(child)) {
                            return false;
                        }
                    }
                }
                else {
                    return processor.test(file);
                }
                return true;
            }

        }
        if (jarFile != null) {
            new Visitor().accept(jarFile);
        }
    }

    public static void consumePersistentObjects(
        HbmHibernateMapping mappings,
        Consumer<? super HbmClassBase> classConsumer,
        final Consumer<? super HbmEmbeddedAttributeBase> componentConsumer
    ) {
        HbmAttributeVisitorAdapter componentVisitor = new HbmAttributeVisitorAdapter() {
            @Override
            public void visitEmbeddedAttributeBase(HbmEmbeddedAttributeBase embeddedAttributeBase) {
                componentConsumer.accept(embeddedAttributeBase);
                embeddedAttributeBase.visitAttributes(this);
            }
        };
        final Consumer<HbmClassBase> consumer = hbmClassBase -> {
            if (classConsumer != null) {
                classConsumer.accept(hbmClassBase);
            }
            if (componentConsumer != null) {
                hbmClassBase.visitAttributes(componentVisitor);
            }
        };
        Predicate<HbmSubclass> subclassProcessor = new Predicate<>() {
            @Override
            public boolean test(HbmSubclass hbmSubclass) {
                consumer.accept(hbmSubclass);
                ContainerUtil.process(hbmSubclass.getSubclasses(), this);
                return true;
            }
        };
        Predicate<HbmUnionSubclass> unionSubclassProcessor = new Predicate<>() {
            @Override
            public boolean test(HbmUnionSubclass hbmSubclass) {
                consumer.accept(hbmSubclass);
                ContainerUtil.process(hbmSubclass.getUnionSubclasses(), this);
                return true;
            }
        };
        Predicate<HbmJoinedSubclass> joinedSubclassProcessor = new Predicate<>() {
            @Override
            public boolean test(HbmJoinedSubclass hbmSubclass) {
                consumer.accept(hbmSubclass);
                ContainerUtil.process(hbmSubclass.getJoinedSubclasses(), this);
                return true;
            }
        };
        Predicate<HbmClass> classProcessor = hbmClass -> {
            consumer.accept(hbmClass);
            ContainerUtil.process(hbmClass.getSubclasses(), subclassProcessor);
            ContainerUtil.process(hbmClass.getJoinedSubclasses(), joinedSubclassProcessor);
            ContainerUtil.process(hbmClass.getUnionSubclasses(), unionSubclassProcessor);
            return true;
        };
        ContainerUtil.process(mappings.getClasses(), classProcessor);
        ContainerUtil.process(mappings.getJoinedSubclasses(), joinedSubclassProcessor);
        ContainerUtil.process(mappings.getSubclasses(), subclassProcessor);
        ContainerUtil.process(mappings.getUnionSubclasses(), unionSubclassProcessor);
    }

    public static <T, S extends GenericValue<T>, U extends Collection<T>, V extends Collection<S>> U getGenericValues(V values, U result) {
        for (S value : values) {
            ContainerUtil.addIfNotNull(result, value.getValue());
        }
        return result;
    }

    public static <S extends GenericValue, U extends Collection<String>, V extends Collection<S>> U getStringValues(V values, U result) {
        for (S value : values) {
            ContainerUtil.addIfNotNull(result, value.getStringValue());
        }
        return result;
    }

    public static boolean isEmbedded(HbmCompositeId compositeId) {
        return StringUtil.isNotEmpty(compositeId.getClazz().getStringValue()) && !Boolean.TRUE.equals(compositeId.getMapped().getValue());
    }

    public static Map<String, String> getSessionFactoryProperties(SessionFactory factory) {
        THashMap<String, String> result = new THashMap<>();
        for (Property<Object> property : factory.getProperties()) {
            String name = property.getName().getValue();
            String value = property.getStringValue();
            String shortName = getPropertyShortName(name);
            if (StringUtil.isNotEmpty(shortName) && StringUtil.isNotEmpty(value)) {
                result.put(shortName, value);
            }
        }
        return result;
    }

    @Nullable
    public static String getPropertyShortName(String name) {
        return name != null && name.startsWith(HibernatePropertiesConstants.HIBERNATE_PREFIX) ?
            name.substring(HibernatePropertiesConstants.HIBERNATE_PREFIX.length()) : name;
    }

    @Nullable
    public static Property<Object> findSessionFactoryProperty(SessionFactory factory, String propertyName) {
        String propertyShortName = getPropertyShortName(propertyName);
        for (Property<Object> property : factory.getProperties()) {
            String name = property.getName().getValue();
            String shortName = getPropertyShortName(name);
            if (StringUtil.isNotEmpty(shortName) && Comparing.strEqual(propertyShortName, shortName)) {
                return property;
            }
        }
        return null;
    }

    public static Property<Object> setSessionFactoryProperty(SessionFactory factory, String propertyName, String value) {
        Property<Object> existingProperty = findSessionFactoryProperty(factory, propertyName);
        Property<Object> property = existingProperty == null ? factory.addProperty() : existingProperty;
        if (existingProperty == null) {
            property.getName().setStringValue(propertyName);
        }
        property.setStringValue(value);
        return property;
    }

    @RequiredReadAction
    public static String getDefaultDialectValue(PsiElement element, String jdbcUrl) {
        StringTokenizer st = new StringTokenizer(jdbcUrl, ":");
        if (st.hasMoreTokens()) {
            st.nextToken();
        }
        else {
            return "";
        }
        if (!st.hasMoreTokens()) {
            return "";
        }
        String token = st.nextToken().toLowerCase();
        List<String> dialects = new ArrayList<>();
        for (PsiReference reference : element.getReferences()) {
            Object[] variants = reference.getVariants();
            for (Object variant : variants) {
                Object obj = variant instanceof LookupElement lookupElem ? lookupElem.getObject() : null;
                String variantStr = obj instanceof PsiClass psiClass ? psiClass.getQualifiedName() : null;
                if (variantStr != null && variantStr.toLowerCase().contains(token)) {
                    dialects.add(variantStr);
                }
            }
        }
        if (dialects.isEmpty()) {
            return "";
        }
        else {
            Collections.sort(dialects);
            return dialects.get(0);
        }
    }
}
