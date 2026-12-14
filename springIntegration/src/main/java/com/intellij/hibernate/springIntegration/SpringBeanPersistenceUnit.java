package com.intellij.hibernate.springIntegration;

import com.intellij.hibernate.model.xml.config.HibernateConfiguration;
import com.intellij.hibernate.model.xml.config.SessionFactory;
import com.intellij.hibernate.util.HibernateUtil;
import com.intellij.jam.model.util.JamCommonUtil;
import com.intellij.java.language.psi.JavaPsiFacade;
import com.intellij.java.language.psi.PsiClass;
import com.intellij.java.language.psi.PsiJavaPackage;
import com.intellij.persistence.model.PersistenceListener;
import com.intellij.persistence.model.PersistenceMappings;
import com.intellij.persistence.model.PersistencePackage;
import com.intellij.persistence.model.helpers.PersistenceUnitModelHelper;
import com.intellij.spring.impl.ide.model.SpringUtils;
import com.intellij.spring.impl.ide.model.converters.ResourceResolverUtils;
import com.intellij.spring.impl.ide.model.xml.beans.*;
import consulo.annotation.access.RequiredReadAction;
import consulo.application.util.CachedValue;
import consulo.application.util.CachedValueProvider;
import consulo.application.util.CachedValuesManager;
import consulo.language.psi.*;
import consulo.module.Module;
import consulo.util.collection.ContainerUtil;
import consulo.util.dataholder.Key;
import consulo.util.lang.StringUtil;
import consulo.xml.dom.DomElement;
import consulo.xml.dom.GenericDomValue;
import consulo.xml.dom.GenericValue;
import consulo.xml.language.psi.XmlElement;
import consulo.xml.language.psi.XmlTag;
import gnu.trove.THashSet;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.*;

/**
 * @author Gregory.Shrago
 */
@SuppressWarnings({"unchecked", "rawtypes"})
public class SpringBeanPersistenceUnit implements PersistencePackage, PersistenceUnitModelHelper {
  public static final String SESSION_FACTORY = "org.springframework.orm.hibernate3.LocalSessionFactoryBean";
  public static final String SESSION_FACTORY_1_0 = "org.springframework.orm.hibernate.LocalSessionFactoryBean";
  public static final String ANNO_SESSION_FACTORY = "org.springframework.orm.hibernate3.annotation.AnnotationSessionFactoryBean";

  public static final String CACHEABLE_MAPPING_LOCATIONS = "cacheableMappingLocations";
  public static final String MAPPING_LOCATIONS = "mappingLocations";
  public static final String MAPPING_RESOURCES = "mappingResources";
  public static final String MAPPING_DIRECTORY_LOCATIONS = "mappingDirectoryLocations";
  public static final String CONFIG_LOCATION = "configLocation";
  public static final String DATASOURCE = "dataSource";

  public static final String ANNOTATED_CLASSES = "annotatedClasses";
  public static final String ANNOTATED_PACKAGES = "annotatedPackages";

  public static final String HIBERNATE_PROPERTIES = "hibernateProperties";

  private final SpringBean myBean;
  private final Module myModule;
  private final boolean mySupportsAnnotations;
  private final CachedValue<Properties> myProperties;
  private final CachedValue<SessionFactory> mySessionFactory;

  /** Helper to access DomElement methods on Spring Bean (which extends old DomElement API) */
  private DomElement beanAsDom() {
    return IntegrationUtil.asDomElement(myBean);
  }

  public SpringBeanPersistenceUnit(final SpringBean bean, final Module module, final boolean supportsAnnotations) {
    myBean = bean;
    myModule = module;
    mySupportsAnnotations = supportsAnnotations;
    myProperties = CachedValuesManager.getManager(myModule.getProject()).createCachedValue(new CachedValueProvider<Properties>() {
      public Result<Properties> compute() {
        final SessionFactory sessionFactory = mySessionFactory.getValue();
        final Object[] dependencies = sessionFactory == null ? new Object[]{getContainingFile()} : new Object[]{getContainingFile(), sessionFactory.getContainingFile()};
        return new Result<>(getPersistenceUnitPropertiesInner(), dependencies);
      }
    }, false);
    mySessionFactory = CachedValuesManager.getManager(myModule.getProject()).createCachedValue(() -> {
      final SessionFactory factory = getSessionFactoryInner();
      final Object[] dependencies = factory == null
        ? new Object[]{getContainingFile()}
        : new Object[]{getContainingFile(), factory.getContainingFile()};
      return new CachedValueProvider.Result<>(factory, dependencies);
    }, false);
    final XmlElement element = beanAsDom().getXmlElement();
    if (element != null) {
      element.putUserData(PersistencePackage.PERSISTENCE_UNIT_KEY, this);
    }
  }

  @Override
  public <T> T getUserData(final Key<T> key) {
    return beanAsDom().getUserData(key);
  }

  @Override
  public <T> void putUserData(final Key<T> key, final T value) {
    beanAsDom().putUserData(key, value);
  }

  public boolean supportsAnnotations() {
    return mySupportsAnnotations;
  }

  @Override
  public GenericValue<String> getName() {
    return myBean.getId();
  }

  @Override
  public PersistenceUnitModelHelper getModelHelper() {
    return this;
  }

  @Override
  public boolean isValid() {
    return beanAsDom().isValid();
  }

  public SpringBean getBean() {
    return myBean;
  }

  @Nullable
  @Override
  public XmlTag getXmlTag() {
    return beanAsDom().getXmlTag();
  }

  @Override
  public PsiManager getPsiManager() {
    final XmlElement element = beanAsDom().getXmlElement();
    return element == null? PsiManager.getInstance(myModule.getProject()) : element.getManager();
  }

  @Nullable
  @Override
  public Module getModule() {
    return myModule;
  }

  @Nullable
  @Override
  public PsiElement getIdentifyingPsiElement() {
    return beanAsDom().getXmlElement();
  }

  @Nullable
  @Override
  public PsiFile getContainingFile() {
    final XmlElement element = beanAsDom().getXmlElement();
    return element == null ? null : element.getContainingFile();
  }

  @Nonnull
  @Override
  @RequiredReadAction
  public <V extends PersistenceMappings> List<? extends GenericValue<V>> getMappingFiles(final Class<V> mappingsClass) {
    final ArrayList<V> mappings = new ArrayList<>();
    addMappings(mappings, mappingsClass, SpringUtils.findPropertyByName(myBean, MAPPING_LOCATIONS, true), false);
    addMappings(mappings, mappingsClass, SpringUtils.findPropertyByName(myBean, CACHEABLE_MAPPING_LOCATIONS, true), false);
    addMappings(mappings, mappingsClass, SpringUtils.findPropertyByName(myBean, MAPPING_RESOURCES, true), false);
    addMappings(mappings, mappingsClass, SpringUtils.findPropertyByName(myBean, MAPPING_DIRECTORY_LOCATIONS, true), true);
    final List<GenericValue<V>> result = ContainerUtil.map2List(mappings, SpringReadOnlyGenericValue::getInstance);
    final SessionFactory sessionFactory = mySessionFactory.getValue();
    if (sessionFactory != null) {
      result.addAll(sessionFactory.getModelHelper().getMappingFiles(mappingsClass));
    }
    return result;
  }

  @RequiredReadAction
  private <V extends PersistenceMappings> void addMappings(final Collection<V> result, final Class<V> mappingsClass, final SpringPropertyDefinition property, boolean directory) {
    if (!(property instanceof SpringProperty)) return;
    if (directory) {
      for (PsiDirectory psiDirectory : ResourceResolverUtils.getResourceItems((SpringProperty)property, new THashSet<PsiDirectory>(), ResourceResolverUtils.DIRECTORY_FILTER)) {
        addMappingsFromDirectory(result, mappingsClass, psiDirectory);
      }
    }
    else {
      for (PsiFile psiFile : ResourceResolverUtils.getResourceItems((SpringProperty)property, new THashSet<PsiFile>(), ResourceResolverUtils.FILE_FILTER)) {
        ContainerUtil.addIfNotNull(result, JamCommonUtil.getRootElement(psiFile, mappingsClass, myModule));
      }
    }
  }

  @RequiredReadAction
  private <V extends PersistenceMappings> void addMappingsFromDirectory(final Collection<V> result, final Class<V> mappingsClass, final PsiDirectory psiDirectory) {
    for (PsiFile psiFile : psiDirectory.getFiles()) {
      ContainerUtil.addIfNotNull(result, JamCommonUtil.getRootElement(psiFile, mappingsClass, myModule));
    }
    for (PsiDirectory directory : psiDirectory.getSubdirectories()) {
      addMappingsFromDirectory(result, mappingsClass, directory);
    }
  }

  @Nonnull
  @Override
  public List<? extends PersistenceListener> getPersistentListeners() {
    return Collections.emptyList();
  }

  @Nonnull
  @Override
  public List<? extends GenericValue<PsiFile>> getJarFiles() {
    final SessionFactory sessionFactory = mySessionFactory.getValue();
    return sessionFactory == null ? Collections.<GenericValue<PsiFile>>emptyList() : sessionFactory.getModelHelper().getJarFiles();
  }

  @Nonnull
  @Override
  public List<? extends GenericValue<PsiClass>> getClasses() {
    if (!mySupportsAnnotations) return Collections.emptyList();
    final SpringPropertyDefinition property = SpringUtils.findPropertyByName(myBean, ANNOTATED_CLASSES, true);
    if (!(property instanceof SpringProperty)) return Collections.emptyList();
    List<GenericValue<PsiClass>> result = new ArrayList<>();
    ResourceResolverUtils.processSpringValues(
      (SpringProperty) property,
      (domValue, s) -> {
        final Object o = ((GenericDomValue) IntegrationUtil.asDomElement(domValue)).getValue();
        if (o instanceof PsiClass) {
          result.add((GenericValue<PsiClass>) domValue);
        }
        return true;
      }
    );
    final SessionFactory sessionFactory = mySessionFactory.getValue();
    if (sessionFactory != null) {
      result.addAll(sessionFactory.getModelHelper().getClasses());
    }
    return result;
  }

  @Nonnull
  @Override
  public List<? extends GenericValue<PsiJavaPackage>> getPackages() {
    if (!mySupportsAnnotations) return Collections.emptyList();
    final SpringPropertyDefinition property = SpringUtils.findPropertyByName(myBean, ANNOTATED_PACKAGES, true);
    if (!(property instanceof SpringProperty)) return Collections.emptyList();
    final PsiManager manager = PsiManager.getInstance(myModule.getProject());
    final List<GenericValue<PsiJavaPackage>> result = new ArrayList<>();
    ResourceResolverUtils.processSpringValues((SpringProperty)property, (domValue, s) -> {
      ResourceResolverUtils.processSeparatedString(s, ",", (str, integer) -> {
        final PsiJavaPackage aPackage = JavaPsiFacade.getInstance(manager.getProject()).findPackage(str.trim());
        if (aPackage != null) {
          result.add(SpringReadOnlyGenericValue.getInstance(aPackage));
        }
        return true;
      });
      return true;
    });
    final SessionFactory sessionFactory = mySessionFactory.getValue();
    if (sessionFactory != null) {
      result.addAll((Collection) sessionFactory.getModelHelper().getPackages());
    }
    return result;
  }

  @Nullable
  @Override
  public GenericValue<String> getDataSourceName() {
    final SpringPropertyDefinition property = SpringUtils.findPropertyByName(myBean, DATASOURCE, true);
    if (property != null) {
      final SpringBeanPointer springBean = SpringUtils.getReferencedSpringBean(property);
      if (springBean != null) {
        final String name = springBean.getName();
        return StringUtil.isNotEmpty(name)? SpringReadOnlyGenericValue.getInstance(name) : null;
      }
    }
    return null;
  }

  @Nonnull
  @Override
  public Properties getPersistenceUnitProperties() {
    return myProperties.getValue();
  }

  @Nonnull
  private Properties getPersistenceUnitPropertiesInner() {
    final Properties result = new Properties();
    final SessionFactory sessionFactory = mySessionFactory.getValue();
    if (sessionFactory != null) {
      result.putAll(sessionFactory.getModelHelper().getPersistenceUnitProperties());
    }
    if (SpringUtils.findPropertyByName(myBean, HIBERNATE_PROPERTIES, true) instanceof SpringProperty springProperty) {
      final Props props = springProperty.getProps();
      for (Prop prop : props.getProps()) {
        // SpringUtils.getValueVariants expects SpringPropertyDefinition or old GenericDomValue;
        // Prop extends old GenericDomValue but not SpringPropertyDefinition, so invoke via reflection-like raw cast
        final Collection<String> variants = getValueVariantsRaw(prop);
        result.put(HibernateUtil.getFullPropertyName(prop.getKey().getValue()), variants.isEmpty()? "" : variants.iterator().next());
      }
    }
    return result;
  }

  @Nullable
  private SessionFactory getSessionFactoryInner() {
    final SpringPropertyDefinition configProperty = SpringUtils.findPropertyByName(myBean, SpringBeanPersistenceUnit.CONFIG_LOCATION, true);
    if (configProperty instanceof SpringProperty springProperty) {
      final ArrayList<PsiFileSystemItem> files =
          ResourceResolverUtils.getResourceItems(springProperty, new ArrayList<>(), ResourceResolverUtils.FILE_FILTER);
      if (!files.isEmpty()) {
        final HibernateConfiguration element = JamCommonUtil.getRootElement((PsiFile)files.get(0), HibernateConfiguration.class, myModule);
        if (element != null) {
          return element.getSessionFactory();
        }
      }
    }
    return null;
  }

  /**
   * Calls SpringUtils.getValueVariants() via reflection, because the method
   * expects the old consulo.xml.util.xml.GenericDomValue which is no longer
   * on the compile classpath. At runtime, Prop implements the old interface.
   */
  @SuppressWarnings("unchecked")
  private static Collection<String> getValueVariantsRaw(Object domValue) {
    try {
      for (java.lang.reflect.Method m : SpringUtils.class.getMethods()) {
        if ("getValueVariants".equals(m.getName())
            && m.getParameterCount() == 1
            && m.getParameterTypes()[0].isInstance(domValue)) {
          return (Collection<String>) m.invoke(null, domValue);
        }
      }
    } catch (Exception e) {
      // fall through
    }
    return Collections.emptyList();
  }

  @Override
  public boolean equals(final Object o) {
    if (this == o) return true;
    if (o == null || getClass() != o.getClass()) return false;

    final SpringBeanPersistenceUnit that = (SpringBeanPersistenceUnit)o;

    return myBean.equals(that.myBean)
      && myModule.equals(that.myModule);
  }

  @Override
  public int hashCode() {
    return 31 * myBean.hashCode() + myModule.hashCode();
  }
}
