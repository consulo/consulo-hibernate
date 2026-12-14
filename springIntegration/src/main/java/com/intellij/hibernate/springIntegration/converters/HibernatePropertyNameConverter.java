package com.intellij.hibernate.springIntegration.converters;

import com.intellij.hibernate.HibernateConvertersRegistry;
import com.intellij.hibernate.HibernateManager;
import com.intellij.hibernate.model.xml.config.Property;
import com.intellij.hibernate.springIntegration.IntegrationUtil;
import com.intellij.spring.impl.ide.model.xml.beans.Prop;
import com.intellij.spring.impl.ide.model.xml.beans.Props;
import com.intellij.spring.impl.ide.model.xml.beans.SpringBean;
import com.intellij.spring.impl.ide.model.xml.beans.SpringProperty;
import consulo.util.lang.StringUtil;
import consulo.xml.dom.ConvertContext;
import consulo.xml.dom.Converter;
import consulo.xml.dom.GenericDomValue;
import consulo.xml.dom.ResolvingConverter;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;

import java.util.*;
import java.util.function.Predicate;

public class HibernatePropertyNameConverter extends ResolvingConverter<String> implements Predicate<GenericDomValue> {
    private static final String HIBERNATE_PROPERTIES = "hibernateProperties";

    @Nonnull
    @Override
    public Collection<? extends String> getVariants(ConvertContext context) {
        HibernateConvertersRegistry convertersRegistry =
            HibernateManager.getInstance(context.getPsiManager().getProject()).getConvertersRegistry();

        Map<String, Converter> converters = convertersRegistry.getConverters(Property.class);
        List<String> definedProperties = getDefinedPropertyKeys(context);

        Set<String> allPropertyNames = converters.keySet();
        allPropertyNames.removeAll(definedProperties);

        return allPropertyNames;
    }

    private static List<String> getDefinedPropertyKeys(ConvertContext context) {
        List<String> keys = new ArrayList<>();
        Props props = IntegrationUtil.getParentOfType(context.getInvocationElement(), Props.class, false);
        if (props != null) {
            for (Prop prop : props.getProps()) {
                String value = prop.getKey().getStringValue();
                if (StringUtil.isNotEmpty(value)) {
                    keys.add(value);
                }
            }
        }
        return keys;
    }

    @Override
    public String fromString(@Nullable String s, ConvertContext context) {
        return s;
    }

    @Override
    public String toString(@Nullable String s, ConvertContext context) {
        return s;
    }

    @Override
    public boolean test(GenericDomValue domValue) {
        SpringProperty springProperty = IntegrationUtil.getParentOfType(domValue, SpringProperty.class, false);
        if (springProperty != null && HIBERNATE_PROPERTIES.equals(springProperty.getName().getStringValue())) {
            SpringBean springBean = IntegrationUtil.getParentOfType(domValue, SpringBean.class, false);
            return IntegrationUtil.isSessionFactoryBean(springBean, false, true);
        }
        return false;
    }
}
