/*
 * Copyright (c) 2000-2007 JetBrains s.r.o. All Rights Reserved.
 */

package com.intellij.hibernate.impl.engine;

import com.intellij.hibernate.localize.HibernateLocalize;
import com.intellij.jpa.AbstractQlPersistenceModel;
import com.intellij.jpa.util.JpaUtil;
import com.intellij.persistence.DatabaseIcons;
import com.intellij.persistence.PersistenceIcons;
import com.intellij.persistence.facet.PersistenceFacetBase;
import com.intellij.persistence.facet.PersistenceFacetConfiguration;
import com.intellij.persistence.model.PersistenceMappings;
import com.intellij.persistence.model.PersistencePackage;
import com.intellij.persistence.run.AbstractQueryLanguageConsole;
import com.intellij.persistence.run.ConsoleContextProvider;
import com.intellij.persistence.run.ConsoleHistoryModel;
import com.intellij.persistence.run.ConsoleRunConfiguration;
import com.intellij.persistence.util.PersistenceCommonUtil;
import com.intellij.persistence.util.PersistenceModelBrowser;
import com.intellij.ql.psi.QlFile;
import consulo.application.Result;
import consulo.codeEditor.Editor;
import consulo.dataContext.DataManager;
import consulo.disposer.Disposer;
import consulo.execution.executor.DefaultRunExecutor;
import consulo.execution.localize.ExecutionLocalize;
import consulo.execution.runner.ExecutionEnvironment;
import consulo.execution.runner.ProgramRunner;
import consulo.execution.runner.RunnerRegistry;
import consulo.execution.ui.console.ConsoleView;
import consulo.execution.ui.console.ConsoleViewContentType;
import consulo.execution.ui.layout.PlaceInGrid;
import consulo.execution.ui.layout.RunnerLayoutUi;
import consulo.language.editor.WriteCommandAction;
import consulo.language.editor.ui.awt.EditorTextField;
import consulo.platform.base.icon.PlatformIconGroup;
import consulo.process.ExecutionException;
import consulo.project.Project;
import consulo.sql.language.SqlLanguage;
import consulo.ui.annotation.RequiredUIAccess;
import consulo.ui.event.details.KeyCode;
import consulo.ui.event.details.KeyStroke;
import consulo.ui.event.details.ModifiedInputDetails.Modifier;
import consulo.ui.ex.action.*;
import consulo.ui.ex.awt.Messages;
import consulo.ui.ex.content.Content;
import consulo.ui.ex.keymap.util.KeymapUtil;
import consulo.ui.image.Image;
import consulo.util.lang.Pair;
import consulo.util.lang.StringUtil;
import consulo.xml.dom.DomElement;
import jakarta.annotation.Nonnull;

import javax.swing.*;
import java.util.Collections;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;

/**
 * @author Gregory.Shrago
 */
public class HibernateConsole extends AbstractQueryLanguageConsole {
    private final ConsoleHistoryModel myHistory = new ConsoleHistoryModel();
    private final HibernateConsoleContextProvider.HibernateRunContext myRunContext;
    private final String myQuery;
    private EditorTextField myEditorField;
    private AnAction myRunAction;
    private AnAction mySqlAction;
    private QlFile myFile;
    private AnAction myHistoryNextAction;
    private AnAction myHistoryPrevAction;

    public static void openHqlConsole(
        Project project,
        Editor editor,
        PersistenceFacetBase<PersistenceFacetConfiguration, PersistencePackage> curFacet,
        PersistencePackage curUnit,
        String query,
        AnActionEvent event
    ) {
        ConsoleRunConfiguration.chooseConfigurationType(project, editor, event, configuration -> {
            if (configuration == null) {
                return;
            }
            ConsoleRunConfiguration realConfiguration = configuration.clone();

            ConsoleContextProvider.ConsoleContext context =
                new HibernateConsoleContextProvider().createConsoleContext(curFacet, curUnit, query);
            realConfiguration.setConsoleContext(context);
            realConfiguration.setName(HibernateLocalize.titleHqlConsole(
                context.getProvider().getDisplayName(),
                configuration.getName(),
                curFacet.getModule().getName(),
                curUnit.getName().getValue()
            ).get());

            //final RunManagerEx runManager = RunManagerEx.getInstanceEx(project);
            //final Map<String, BeforeRunTask> steps = runManager.getBeforeRunTasks(realConfiguration);
            //steps.remove(ExecutionBundle.message("before.launch.compile.step"));
            //((RunManagerImpl)runManager).setBeforeRunTasks(realConfiguration, steps);
            ProgramRunner runner = RunnerRegistry.getInstance().findRunnerById(DefaultRunExecutor.EXECUTOR_ID);
            if (runner != null) {
                try {
                    ExecutionEnvironment env =
                        new ExecutionEnvironment(realConfiguration, DefaultRunExecutor.getRunExecutorInstance(), project, null);
                    env.setDataContext(DataManager.getInstance().getDataContext());
                    runner.execute(env);
                }
                catch (ExecutionException e) {
                    Messages.showErrorDialog(project, e.getMessage(), ExecutionLocalize.errorCommonTitle().get());
                }
            }
        });
    }

    public HibernateConsole(Project project, String title, String query, HibernateConsoleContextProvider.HibernateRunContext runContext) {
        super(project, title);
        myQuery = StringUtil.notNullize(query);
        myRunContext = runContext;
        myRunContext.getEngine().setOutputHandler(createOutputHandler());
        Disposer.register(this, runContext.getEngine());
    }

    public boolean isReady() {
        return !getEngine().isWaitingForResponse();
    }

    public HibernateEngine getEngine() {
        return myRunContext.getEngine();
    }

    @Override
    public void runTask(Runnable task) {
        if (getEngine().isInitialized()) {
            super.runTask(task);
        }
        else {
            getEngine().ensureInitialized().doWhenDone(() -> HibernateConsole.super.runTask(task));
        }
    }

    @Override
    protected void printError(Throwable throwable) {
        if (!consulo.util.lang.ExceptionUtil.getThrowableText(throwable).contains("org.hibernate.") &&
            !(throwable instanceof IllegalStateException)) {
            LOG.error(throwable);
        }
        else {
            super.printError(throwable);
        }
    }

    @Override
    protected void buildConsoleUi(ConsoleView consoleView) {
        RunnerLayoutUi layoutUi = getUi();
        layoutUi.getContentManager().addUiDataProvider(sink -> sink.set(ConsoleContextProvider.RUN_CONTEXT, myRunContext));
        if (myEditorField == null) {
            PersistenceFacetBase<?, PersistencePackage> facet = myRunContext.getFacet();
            Pair<EditorTextField, QlFile> pair = JpaUtil.createQlEditor(
                facet.getModule().getProject(),
                myQuery,
                false,
                facet.getQlLanguage(),
                new MyAbstractQlPersistenceModel(facet, myRunContext.getPersistenceUnit())
            );
            myEditorField = pair.getFirst();
            myFile = pair.getSecond();
        }
        getTabularDataHandler().resetOutputTabCounter();

        layoutUi.getDefaults().initTabDefaults(0, HibernateLocalize.hqlconsoleTabTitle().get(), null);
        Content input = layoutUi.createContent(
            ID_INPUT,
            wrap(myEditorField.getComponent()),
            HibernateLocalize.hqlconsoleTabTitleInput().get(),
            PersistenceIcons.CONSOLE_ICON,
            myEditorField.getComponent()
        );
        Content output = layoutUi.createContent(
            ID_OUTPUT,
            wrap(consoleView.getComponent()),
            HibernateLocalize.hqlconsoleTabTitleOutput().get(),
            PersistenceIcons.CONSOLE_OUTPUT_ICON,
            consoleView.getPreferredFocusableComponent()
        );
        input.setActions(createActionGroup(), ActionPlaces.UNKNOWN, myEditorField.getComponent());
        input.setCloseable(false);
        output.setCloseable(false);
        layoutUi.addContent(input, 0, PlaceInGrid.center, false);
        layoutUi.addContent(output, 0, PlaceInGrid.bottom, false);
    }

    @Override
    protected JComponent getEditorComponent() {
        return myEditorField.getComponent();
    }

    @Nonnull
    @Override
    protected String getConsoleId() {
        return "HibernateConsole";
    }

    @Override
    public void dispose() {
        super.dispose();
    }

    public void executeQuery(String query) {
        myHistory.addToHistory(query);
        getConsoleView().print("> " + query + "\n", ConsoleViewContentType.USER_INPUT);
        getEngine().executeHqlQuery(query, Collections.<String, String>emptyMap());
    }

    protected void doAfterCommandResultDisplayed() {
        if (myHistory.hasHistory(true)) {
            String text1 = KeymapUtil.getShortcutText(myHistoryNextAction.getShortcutSet().getShortcuts()[0]);
            String text2 = KeymapUtil.getShortcutText(myHistoryPrevAction.getShortcutSet().getShortcuts()[0]);
            // StatusBar.setInfo() was removed in Consulo 3
            // WindowManager.getInstance().getIdeFrame(getProject()).getStatusBar().setInfo(DatabaseMessages.message("jdbc.console.history.message.0.1", text1, text2));
        }
    }

    public void generateSQL(String query) {
        try {
            getConsoleView().print("> " + query + "\n", ConsoleViewContentType.USER_INPUT);
            if (query.length() > 0) {
                getEngine().getGeneratedSql(query);
            }
        }
        catch (Throwable ex) {
            printError(ex);
        }
    }

    public void generateDDL() {
        try {
            getEngine().getGeneratedDdl();
        }
        catch (Throwable ex) {
            printError(ex);
        }
    }

    private DefaultActionGroup createActionGroup() {
        DefaultActionGroup group = new DefaultActionGroup();
        myRunAction = new LegacyAnAction(
            HibernateLocalize.hqlconsoleActionExecuteQuery(),
            HibernateLocalize.hqlconsoleActionExecuteQuery(),
            PlatformIconGroup.actionsExecute()
        ) {
            @Override
            @RequiredUIAccess
            public void actionPerformed(AnActionEvent e) {
                String query = myEditorField.getText().trim();
                myEditorField.selectAll();
                runTask(() -> executeQuery(query));
            }

            @Override
            public void update(AnActionEvent e) {
                e.getPresentation().setEnabled(isReady() && myEditorField != null && myEditorField.getText().trim().length() > 0);
            }
        };
        mySqlAction = new LegacyAnAction(
            HibernateLocalize.hqlconsoleActionGenerateSql(),
            HibernateLocalize.hqlconsoleActionGenerateSql(),
            Image.empty(16)
        ) {
            @Override
            @RequiredUIAccess
            public void actionPerformed(AnActionEvent e) {
                String query = myEditorField.getText().trim();
                runTask(() -> generateSQL(query));
            }

            @Override
            public void update(AnActionEvent e) {
                e.getPresentation().setEnabled(isReady() && myEditorField != null && myEditorField.getText().trim().length() > 0);
            }
        };
        AnAction ddlAction = new LegacyAnAction(
            HibernateLocalize.hqlconsoleActionGenerateDdl(),
            HibernateLocalize.hqlconsoleActionGenerateDdl(),
            DatabaseIcons.DATASOURCE_ICON
        ) {
            @Override
            @RequiredUIAccess
            public void actionPerformed(AnActionEvent e) {
                runTask(() -> generateDDL());
            }

            @Override
            public void update(AnActionEvent e) {
                e.getPresentation().setEnabled(isReady());
            }
        };
        group.add(myRunAction);
        group.add(mySqlAction);
        group.add(ddlAction);
        myRunAction.registerCustomShortcutSet(
            new CustomShortcutSet(KeyStroke.pressed(KeyCode.ENTER, Modifier.CTRL)),
            myEditorField.getComponent()
        );
        mySqlAction.registerCustomShortcutSet(
            new CustomShortcutSet(KeyStroke.pressed(KeyCode.ENTER, Modifier.CTRL, Modifier.SHIFT)),
            myEditorField.getComponent()
        );

        BiConsumer<AnActionEvent, String> historyProcessor = (e, s) -> new WriteCommandAction(getProject(), myFile) {
            @Override
            protected void run(Result result) throws Throwable {
                myEditorField.getDocument().setText(s == null ? "" : s);
            }
        }.execute();
        myHistoryNextAction = ConsoleHistoryModel.createHistoryAction(myHistory, true, historyProcessor);
        myHistoryPrevAction = ConsoleHistoryModel.createHistoryAction(myHistory, false, historyProcessor);
        myHistoryNextAction.registerCustomShortcutSet(myHistoryNextAction.getShortcutSet(), myEditorField.getComponent());
        myHistoryPrevAction.registerCustomShortcutSet(myHistoryPrevAction.getShortcutSet(), myEditorField.getComponent());
        return group;
    }

    private static class MyAbstractQlPersistenceModel extends AbstractQlPersistenceModel {
        private final PersistenceFacetBase<?, PersistencePackage> myFacet;
        private final PersistencePackage myPersistenceUnit;

        public MyAbstractQlPersistenceModel(PersistenceFacetBase<?, PersistencePackage> facet, PersistencePackage persistenceUnit) {
            myFacet = facet;
            myPersistenceUnit = persistenceUnit instanceof DomElement
                ? (PersistencePackage) ((DomElement) persistenceUnit).createStableCopy() : persistenceUnit;
        }

        @Override
        protected void processPersistenceMappings(BiPredicate<PersistenceMappings, PersistenceModelBrowser> processor) {
            // TODO: FacetUtil.isRegistered() was removed; assume facet is valid if module is not disposed
            if (myFacet.getModule() != null && !myFacet.getModule().isDisposed() && myPersistenceUnit.isValid()) {
                PersistenceMappings entityMappings = myFacet.getEntityMappings(myPersistenceUnit);
                PersistenceModelBrowser browser =
                    PersistenceCommonUtil.createFacetAndUnitModelBrowser(myFacet, myPersistenceUnit, null);
                processor.test(entityMappings, browser);
            }
        }

        @Override
        protected boolean isHibernate() {
            return myFacet.getQlLanguage() == SqlLanguage.INSTANCE;
        }

        @Nonnull
        @Override
        protected List<? extends PersistenceFacetBase> getPersistenceFacets() {
            return Collections.singletonList(myFacet);
        }
    }
}
