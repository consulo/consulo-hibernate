package com.intellij.hibernate.springIntegration.converters;

import com.intellij.hibernate.HibernateConvertersRegistry;
import com.intellij.hibernate.HibernateManager;
import com.intellij.hibernate.model.xml.config.Property;
import com.intellij.hibernate.springIntegration.IntegrationUtil;
import com.intellij.java.language.psi.PsiType;
import com.intellij.spring.impl.ide.model.xml.beans.Prop;
import com.intellij.spring.impl.ide.model.xml.beans.SpringBean;
import com.intellij.spring.impl.ide.model.xml.beans.SpringProperty;
import consulo.util.lang.Pair;
import consulo.xml.dom.Converter;
import consulo.xml.dom.GenericDomValue;
import consulo.xml.dom.WrappingConverter;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.function.Predicate;

public class HibernatePropertyValueConverter extends WrappingConverter implements Predicate<Pair<PsiType, GenericDomValue>> {
    private static final String HIBERNATE_PROPERTIES = "hibernateProperties";

    @Nullable
    @Override
    public Converter<?> getConverter(@Nonnull GenericDomValue domElement) {
        Prop prop = IntegrationUtil.getParentOfType(domElement, Prop.class, false);
        if (prop != null) {
            String value = prop.getKey().getStringValue();
            if (value != null) {
                HibernateConvertersRegistry convertersRegistry =
                    HibernateManager.getInstance(domElement.getManager().getProject()).getConvertersRegistry();
                return convertersRegistry.getConverter(Property.class, value);
            }
        }
        return null;
    }

    @Override
    public boolean test(Pair<PsiType, GenericDomValue> pair) {
        GenericDomValue domValue = pair.getSecond();
        SpringProperty springProperty = IntegrationUtil.getParentOfType(domValue, SpringProperty.class, false);
        if (springProperty != null && HIBERNATE_PROPERTIES.equals(springProperty.getName().getStringValue())) {
            SpringBean springBean = IntegrationUtil.getParentOfType(domValue, SpringBean.class, false);
            if (springBean != null && IntegrationUtil.isSessionFactoryBean(springBean, false, true)) {
                return true;
            }
        }
        return false;
    }
}
