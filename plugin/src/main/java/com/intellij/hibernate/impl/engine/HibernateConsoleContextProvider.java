package com.intellij.hibernate.impl.engine;

import com.intellij.hibernate.localize.HibernateLocalize;
import com.intellij.hibernate.view.HibernateIcons;
import com.intellij.persistence.PersistenceIcons;
import com.intellij.persistence.facet.PersistenceFacetBase;
import com.intellij.persistence.facet.PersistenceFacetConfiguration;
import com.intellij.persistence.model.PersistencePackage;
import com.intellij.persistence.run.ConsoleContextProvider;
import com.intellij.persistence.run.ConsoleRunConfiguration;
import com.intellij.persistence.util.PersistenceCommonUtil;
import consulo.annotation.access.RequiredReadAction;
import consulo.annotation.component.ExtensionImpl;
import consulo.execution.runner.ExecutionEnvironment;
import consulo.execution.ui.console.TextConsoleBuilder;
import consulo.language.psi.PsiFile;
import consulo.logging.Logger;
import consulo.module.Module;
import consulo.process.ExecutionException;
import consulo.process.event.ProcessListener;
import consulo.project.Project;
import consulo.ui.annotation.RequiredUIAccess;
import consulo.ui.ex.SimpleTextAttributes;
import consulo.ui.ex.action.AnAction;
import consulo.ui.ex.awt.DialogBuilder;
import consulo.ui.ex.awt.DialogWrapper;
import consulo.ui.ex.awt.SimpleColoredComponent;
import consulo.ui.image.Image;
import consulo.util.collection.ContainerUtil;
import consulo.util.lang.Comparing;
import consulo.util.lang.Couple;
import consulo.util.lang.StringUtil;
import consulo.xml.dom.ElementPresentationManager;
import consulo.xml.language.psi.XmlTag;
import jakarta.annotation.Nonnull;
import jakarta.annotation.Nullable;
import org.jdom.Element;

import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * @author Gregory.Shrago
 */
@ExtensionImpl
public class HibernateConsoleContextProvider implements ConsoleContextProvider {
    private static final String PROVIDER_ID = "Hibernate";
    private static final Logger LOG = Logger.getInstance("#com.intellij.hibernate.engine.HibernateConsoleContextProvider");

    @Nonnull
    @Override
    public String getId() {
        return PROVIDER_ID;
    }

    @Override
    public String getDisplayName() {
        return HibernateLocalize.hqlconsoleContextProviderName().get();
    }

    @Override
    public Image getIcon() {
        return HibernateIcons.HIBERNATE_ICON;
    }

    @Override
    public ConsoleContext createConsoleContext() {
        return new HibernateConsoleContext(null, null);
    }

    @Override
    public boolean isAvailable(Project project) {
        return getPossiblePersistenceUnits(project).length != 0;
    }

    @Override
    @RequiredReadAction
    public void setupContextPresentation(Project project, ConsoleContext context, SimpleColoredComponent component) {
        HibernateConsoleContext hibernateContext = (HibernateConsoleContext) context;
        Couple<String> id = hibernateContext.getUnitId();
        UnitInfo unitInfo = ContainerUtil.find(getPossiblePersistenceUnits(project), info -> info.getId().equals(id));
        if (unitInfo == null) {
            component.setIcon(PersistenceIcons.PERSISTENCE_UNIT_ICON);
            component.append(id == null ? "<none>" : id.getFirst() + "/" + id.getSecond(), SimpleTextAttributes.ERROR_ATTRIBUTES);
        }
        else {
            component.setIcon(unitInfo.getIcon());
            component.append(unitInfo.getDisplayName(), SimpleTextAttributes.REGULAR_ATTRIBUTES);
        }
    }

    @Override
    @RequiredUIAccess
    public boolean editContext(ConsoleContext context, Project project) {
        HibernateConsoleContext hibernateContext = (HibernateConsoleContext) context;
        HibernateConsoleContextProvider.UnitInfo[] units = HibernateConsoleContextProvider.getPossiblePersistenceUnits(project);
        Arrays.sort(
            units,
            (o1, o2) -> Comparing.compare(StringUtil.toLowerCase(o1.getDisplayName()), StringUtil.toLowerCase(o2.getDisplayName()))
        );
        JComboBox<HibernateConsoleContextProvider.UnitInfo> comboBox = new JComboBox<>(new DefaultComboBoxModel<>(units));
        comboBox.setRenderer(new DefaultListCellRenderer() {
            @Override
            @RequiredUIAccess
            public Component getListCellRendererComponent(
                JList list,
                Object value,
                int index,
                boolean isSelected,
                boolean cellHasFocus
            ) {
                Component result = super.getListCellRendererComponent(list, value, index, isSelected, cellHasFocus);
                HibernateConsoleContextProvider.UnitInfo element = (HibernateConsoleContextProvider.UnitInfo) value;
                // setIcon expects javax.swing.Icon but element.getIcon() returns consulo.ui.image.Image
                // TODO: implement proper icon conversion
                // setIcon(element.getIcon());
                setText(element.getDisplayName());
                return result;
            }
        });
        comboBox.setEditable(false);

        Couple<String> selectionId = hibernateContext.getUnitId();
        for (HibernateConsoleContextProvider.UnitInfo info : units) {
            if (info.getId().equals(selectionId)) {
                comboBox.setSelectedItem(info);
            }
        }

        JPanel panel = new JPanel(new BorderLayout());
        panel.add(comboBox, BorderLayout.CENTER);

        DialogBuilder builder = new DialogBuilder(project);
        builder.addOkAction();
        builder.addCancelAction();
        builder.setCenterPanel(panel);
        builder.setTitle(HibernateLocalize.hqlconsoleContextUnit());
        if (builder.show() == DialogWrapper.OK_EXIT_CODE) {
            hibernateContext.setUnitId(((HibernateConsoleContextProvider.UnitInfo) comboBox.getSelectedItem()).getId());
            return true;
        }
        return false;
    }

    @RequiredReadAction
    public ConsoleContext createConsoleContext(
        PersistenceFacetBase<PersistenceFacetConfiguration, PersistencePackage> facet,
        PersistencePackage unit,
        String initialText
    ) {
        return new HibernateConsoleContext(new UnitInfo(facet, unit).getId(), initialText);
    }

    public class HibernateConsoleContext implements ConsoleContext {
        private Couple<String> myUnitId;
        private final String myInitialText;

        private HibernateConsoleContext(Couple<String> unitId, String initialText) {
            myUnitId = unitId;
            myInitialText = initialText;
        }

        public Couple<String> getUnitId() {
            return myUnitId;
        }

        public void setUnitId(Couple<String> unitId) {
            myUnitId = unitId;
        }

        @Override
        public Element getState() {
            Element element = new Element("persistenceUnit");
            element.setAttribute("facet", myUnitId == null ? "" : StringUtil.notNullize(myUnitId.getFirst()));
            element.setAttribute("unit", myUnitId == null ? "" : StringUtil.notNullize(myUnitId.getSecond()));
            return element;
        }

        @Override
        public void loadState(Element state) {
            Element child = state.getChild("persistenceUnit");
            if (child != null) {
                myUnitId = Couple.of(child.getAttributeValue("facet"), child.getAttributeValue("unit"));
            }
        }

        @Nonnull
        @Override
        public ConsoleContextProvider getProvider() {
            return HibernateConsoleContextProvider.this;
        }

        @Override
        @RequiredReadAction
        public RunContext createRunContext(ExecutionEnvironment env) throws ExecutionException {
            Project project = env.getProject();
            LOG.assertTrue(project != null);

            UnitInfo pair = myUnitId == null ? null : discoverFacetUnit(project, myUnitId);
            if (pair == null) {
                throw new ExecutionException(HibernateLocalize.hqlconsoleUnitNotFound());
            }

            return new HibernateRunContext(pair.facet, pair.unit, myInitialText, (ConsoleRunConfiguration) env.getRunProfile(), myUnitId);
        }

        @Override
        public ConsoleContext clone() {
            return new HibernateConsoleContext(myUnitId, myInitialText);
        }
    }

    public static class HibernateRunContext implements RunContext {
        private final PersistenceFacetBase<?, PersistencePackage> myFacet;
        private PersistencePackage myPersistenceUnit;

        private final ConsoleRunConfiguration myRunConfiguration;
        private final Couple<String> myUnitId;
        private final HibernateEngine myEngine;
        private final HibernateConsole myConsole;

        private HibernateRunContext(
            PersistenceFacetBase<?, PersistencePackage> facet,
            PersistencePackage persistenceUnit,
            String initialText,
            ConsoleRunConfiguration runConfiguration,
            Couple<String> unitId
        ) {
            myFacet = facet;
            myPersistenceUnit = persistenceUnit;
            myRunConfiguration = runConfiguration;
            myUnitId = unitId;
            myEngine = new HibernateEngine(this);
            myConsole = new HibernateConsole(facet.getModule().getProject(), runConfiguration.getName(), initialText, this);
        }

        public ConsoleRunConfiguration getRunConfiguration() {
            return myRunConfiguration;
        }

        public PersistenceFacetBase<?, PersistencePackage> getFacet() {
            return myFacet;
        }

        @Nullable
        @RequiredReadAction
        public PersistencePackage getPersistenceUnit() {
            if (myPersistenceUnit == null || !myPersistenceUnit.isValid()) {
                UnitInfo pair = discoverFacetUnit(myConsole.getProject(), myUnitId);
                myPersistenceUnit = pair == null ? null : pair.unit;
            }
            return myPersistenceUnit;
        }

        @Nonnull
        @Override
        public Module getModule() {
            return myFacet.getModule();
        }

        @Override
        public ProcessListener getProcessListener() {
            return myEngine.getProcessListener();
        }

        @Override
        public String getMainClassName() {
            return HibernateEngine.MAIN_CLASS;
        }

        @Override
        public String[] getClassPath() {
            return myEngine.getClassPath();
        }

        @Override
        public String getJarPath() {
            return HibernateEngine.getJarPath();
        }

        @Override
        public TextConsoleBuilder getConsoleBuilder() {
            return myConsole.getTextConsoleBuilder();
        }

        @Override
        public AnAction[] getActions() {
            return AnAction.EMPTY_ARRAY;
        }

        @Override
        @RequiredReadAction
        public RunContext checkRunContext() throws ExecutionException {
            if (getPersistenceUnit() == null) {
                throw new ExecutionException(HibernateLocalize.hqlconsoleUnitNotFound());
            }
            return this;
        }

        public HibernateEngine getEngine() {
            return myEngine;
        }

        public HibernateConsole getConsole() {
            return myConsole;
        }
    }

    @Nullable
    @RequiredReadAction
    public static UnitInfo discoverFacetUnit(Project project, Couple<String> unitId) {
        // TODO: FacetPointersManager was removed. Use facet name-based lookup via getPossiblePersistenceUnits instead.
        for (UnitInfo info : getPossiblePersistenceUnits(project)) {
            if (info.getId().equals(unitId)) {
                return info;
            }
        }
        return null;
    }

    @RequiredReadAction
    private static String getUnitId(PersistencePackage unit) {
        String unitName = unit.getName().getValue();
        XmlTag tag = unit.getXmlTag();
        PsiFile containingFile = unit.getContainingFile();
        if (StringUtil.isEmpty(unitName) && tag != null && containingFile != null) {
            unitName = "<anonymous>" + containingFile.getName() + '@' + tag.getTextOffset();
        }
        LOG.assertTrue(unitName != null);
        return unitName;
    }

    public static class UnitInfo {
        PersistenceFacetBase<PersistenceFacetConfiguration, PersistencePackage> facet;
        PersistencePackage unit;

        public UnitInfo(PersistenceFacetBase<PersistenceFacetConfiguration, PersistencePackage> facet, PersistencePackage unit) {
            this.facet = facet;
            this.unit = unit;
        }

        @RequiredReadAction
        public String getDisplayName() {
            return constructFacetId(facet) + "/" + getUnitId(unit);
        }

        public Image getIcon() {
            return ElementPresentationManager.getIcon(unit);
        }

        @RequiredReadAction
        public Couple<String> getId() {
            return Couple.of(constructFacetId(facet), getUnitId(unit));
        }
    }

    /**
     * Constructs a stable identifier for a facet, replacing the removed FacetPointersManager.constructId().
     * Uses module name + facet name as a unique key.
     */
    private static String constructFacetId(PersistenceFacetBase<PersistenceFacetConfiguration, PersistencePackage> facet) {
        return facet.getModule().getName() + "/" + facet.getName();
    }

    @SuppressWarnings("unchecked")
    public static UnitInfo[] getPossiblePersistenceUnits(Project project) {
        List<UnitInfo> model = new ArrayList<>();
        // TODO: PersistenceCommonUtil.getAllPersistenceFacets returns PersistenceModuleExtension instances.
        // In the current transitional state, the actual instances are PersistenceFacetBase subclasses.
        for (Object ext : PersistenceCommonUtil.getAllPersistenceFacets(project)) {
            if (!(ext instanceof PersistenceFacetBase)) {
                continue;
            }
            PersistenceFacetBase<PersistenceFacetConfiguration, PersistencePackage> facet =
                (PersistenceFacetBase<PersistenceFacetConfiguration, PersistencePackage>) ext;
            if (!HibernateEngine.isAvailable(facet.getModule())) {
                continue;
            }
            for (PersistencePackage unit : facet.getPersistenceUnits()) {
                model.add(new UnitInfo(facet, unit));
            }
        }
        return model.toArray(new UnitInfo[model.size()]);
    }
}
