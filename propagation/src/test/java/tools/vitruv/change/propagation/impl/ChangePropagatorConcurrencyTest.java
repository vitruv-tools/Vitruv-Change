package tools.vitruv.change.propagation.impl;

import static edu.kit.ipd.sdq.commons.util.org.eclipse.emf.ecore.resource.ResourceSetUtil.withGlobalFactories;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import allElementTypes.AllElementTypesFactory;
import allElementTypes.AllElementTypesPackage;
import allElementTypes.Root;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.Logger;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Configurator;
import org.apache.logging.log4j.core.config.LoggerConfig;
import org.apache.logging.log4j.core.config.Property;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.xmi.impl.XMIResourceFactoryImpl;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.ExtendWith;
import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.uuid.Uuid;
import tools.vitruv.change.atomic.uuid.UuidResolver;
import tools.vitruv.change.composite.MetamodelDescriptor;
import tools.vitruv.change.composite.description.AnnotationSource;
import tools.vitruv.change.composite.description.PropagatedChange;
import tools.vitruv.change.composite.description.TransactionalChange;
import tools.vitruv.change.composite.description.VitruviusChange;
import tools.vitruv.change.composite.description.VitruviusChangeFactory;
import tools.vitruv.change.composite.description.VitruviusChangeResolverFactory;
import tools.vitruv.change.composite.recording.ChangeRecorder;
import tools.vitruv.change.correspondence.Correspondence;
import tools.vitruv.change.correspondence.view.EditableCorrespondenceModelView;
import tools.vitruv.change.interaction.InteractionResultProvider;
import tools.vitruv.change.interaction.UserInteractionBase;
import tools.vitruv.change.interaction.UserInteractionFactory;
import tools.vitruv.change.interaction.UserInteractionOptions;
import tools.vitruv.change.interaction.UserInteractor;
import tools.vitruv.change.propagation.ChangePropagationInvocation;
import tools.vitruv.change.propagation.ChangePropagationSpecificationRepository;
import tools.vitruv.change.propagation.ModelRepositorySnapshot;
import tools.vitruv.change.testutils.RegisterMetamodelsInStandalone;
import tools.vitruv.change.testutils.TestLogging;
import tools.vitruv.change.testutils.TestProject;
import tools.vitruv.change.testutils.TestProjectManager;
import tools.vitruv.change.utils.ResourceAccess;

/**
 * Parallel propagations through one {@link ChangePropagator} share its specifications and its user
 * interactor, at which each propagation registers as observer and listener. Each propagation must
 * nevertheless see and report only its own changes, created objects and user interactions.
 */
@ExtendWith({TestProjectManager.class, TestLogging.class, RegisterMetamodelsInStandalone.class})
class ChangePropagatorConcurrencyTest {
  private static final int THREADS = 4;
  private static final String LOST_OBJECT_WARNING = "Object was created but has no correspondence";

  private DefaultChangeRecordingModelRepository modelRepository;
  private Path testProjectPath;
  private CapturingAppender appender;
  /**
   * Held for the whole test: log4j keeps loggers only weakly, and this test may be the first to
   * use {@link ChangePropagator}, whose static logger then does not exist yet.
   */
  private Logger propagatorLogger;
  private Level previousLevel;

  @BeforeAll
  static void registerResourceFactory() {
    Resource.Factory.Registry.INSTANCE
        .getExtensionToFactoryMap()
        .putIfAbsent("xmi", new XMIResourceFactoryImpl());
  }

  @BeforeEach
  void setUp(@TestProject Path testProjectPath) {
    this.testProjectPath = testProjectPath;
    // The repository itself is not under test here, so its accesses are serialized. All
    // propagations are nevertheless registered at the specification and the user interactor at
    // the same time, see SharedSpecification#setUserInteractor.
    modelRepository = new DefaultChangeRecordingModelRepository(null, testProjectPath) {
      @Override
      public synchronized VitruviusChange<EObject> applyChange(VitruviusChange<Uuid> change) {
        return super.applyChange(change);
      }

      @Override
      public synchronized Iterable<TransactionalChange<EObject>> recordChanges(
          Runnable changeApplicator) {
        return super.recordChanges(changeApplicator);
      }
    };
    appender = new CapturingAppender();
    appender.start();
    propagatorLogger = (Logger) LogManager.getLogger(ChangePropagator.class);
    LoggerConfig previousConfig = propagatorLogger.get();
    previousLevel = previousConfig.getName().equals(propagatorLogger.getName())
        ? previousConfig.getExplicitLevel() : null;
    propagatorLogger.addAppender(appender);
    // Set the level in the logger configuration, not only on the logger instance: an instance
    // level is lost when the instance is garbage collected before ChangePropagator is
    // initialized, or when the loggers are updated from the configuration.
    Configurator.setLevel(propagatorLogger.getName(), Level.WARN);
  }

  @AfterEach
  void tearDown() throws Exception {
    propagatorLogger.removeAppender(appender);
    Configurator.setLevel(propagatorLogger.getName(), previousLevel);
    appender.stop();
    modelRepository.close();
  }

  @Test
  @Timeout(value = 60, unit = TimeUnit.SECONDS)
  void eachPropagationSeesAndReportsOnlyItsOwnChanges() throws Exception {
    SharedSpecification specification = new SharedSpecification();
    ChangePropagator propagator = new ChangePropagator(modelRepository,
        new ChangePropagationSpecificationRepository(List.of(specification),
            Map.of(specification, 0)),
        UserInteractionFactory.instance.createUserInteractor(new ConfirmingResultProvider()));

    Map<String, List<PropagatedChange>> results = new ConcurrentHashMap<>();
    AtomicReference<Throwable> failure = new AtomicReference<>();
    List<Thread> threads = new ArrayList<>();
    for (int t = 0; t < THREADS; t++) {
      String name = "propagation-" + t;
      Thread thread = new Thread(() -> {
        try {
          results.put(name, propagator.propagateChange(createRootInOwnView(name), List.of()));
        } catch (Throwable e) {
          failure.compareAndSet(null, e);
          specification.registered.reset();
        }
      }, name);
      thread.setDaemon(true);
      threads.add(thread);
      thread.start();
    }
    for (Thread thread : threads) {
      thread.join();
    }
    assertNull(failure.get(), () -> "a propagation failed: " + failure.get());

    for (int t = 0; t < THREADS; t++) {
      String name = "propagation-" + t;
      assertEquals(Set.of(modelUri(name)), specification.receivedModels.get(name),
          "the specification must only receive the changes of the model of " + name);
      assertEquals(List.of("confirm " + name), userInteractionMessages(results.get(name)),
          "the result of " + name + " must contain only its own user interaction");
      assertEquals(List.of(specification.createdObjects.get(name)),
          appender.lostObjects.stream()
              .filter(lost -> lost.threadName().equals(name))
              .map(LostObject::object)
              .toList(),
          "the propagation of " + name + " must only collect its own created objects");
    }
  }

  private VitruviusChange<Uuid> createRootInOwnView(String name) {
    ResourceSet viewResourceSet = withGlobalFactories(new ResourceSetImpl());
    try (ChangeRecorder recorder = new ChangeRecorder(viewResourceSet)) {
      recorder.addToRecording(viewResourceSet);
      recorder.beginRecording();
      Root root = AllElementTypesFactory.eINSTANCE.createRoot();
      root.setId(name);
      viewResourceSet.createResource(modelUri(name)).getContents().add(root);
      return VitruviusChangeResolverFactory.forUuids(UuidResolver.create(viewResourceSet))
          .assignIds(recorder.endRecording());
    }
  }

  private URI modelUri(String name) {
    return URI.createFileURI(testProjectPath.resolve("model/" + name + ".xmi").toString());
  }

  private static List<String> userInteractionMessages(List<PropagatedChange> propagatedChanges) {
    return propagatedChanges.stream()
        .flatMap(change -> StreamSupport.stream(
            change.getOriginalChange().getUserInteractions().spliterator(), false))
        .map(UserInteractionBase::getMessage)
        .toList();
  }

  /**
   * One instance serves all propagations. For each propagation, it records the models it receives
   * changes of, creates an object without resource and asks the user for a confirmation.
   */
  private static class SharedSpecification extends AbstractChangePropagationSpecification {
    private final CyclicBarrier registered = new CyclicBarrier(THREADS);
    private final Map<String, Set<URI>> receivedModels = new ConcurrentHashMap<>();
    private final Map<String, EObject> createdObjects = new ConcurrentHashMap<>();

    SharedSpecification() {
      super(MetamodelDescriptor.with(AllElementTypesPackage.eNS_URI),
          MetamodelDescriptor.with(AllElementTypesPackage.eNS_URI));
    }

    /**
     * Called by every propagation after it has registered as observer and listener, so that all
     * propagations wait here until all are registered and thus receive each other's notifications.
     */
    @Override
    public void setUserInteractor(UserInteractor userInteractor) {
      super.setUserInteractor(userInteractor);
      try {
        registered.await(30, TimeUnit.SECONDS);
      } catch (Exception e) {
        throw new IllegalStateException("not all propagations were registered", e);
      }
    }

    @Override
    public boolean usesPreviousState() {
      return false;
    }

    @Override
    public boolean doesHandleChange(EChange<EObject> change,
        EditableCorrespondenceModelView<Correspondence> correspondenceModel) {
      return true;
    }

    @Override
    public ChangePropagationInvocation propagateChanges(List<EChange<EObject>> changes,
        AnnotationSource changeAnnotations,
        EditableCorrespondenceModelView<Correspondence> correspondenceModel,
        ResourceAccess resourceAccess, ModelRepositorySnapshot previousState) {
      String name = Thread.currentThread().getName();
      receivedModels.put(name, VitruviusChangeFactory.getInstance()
          .createTransactionalChange(changes).getAffectedEObjects().stream()
          .map(EObject::eResource)
          .filter(Objects::nonNull)
          .map(Resource::getURI)
          .collect(Collectors.toSet()));
      Root created = AllElementTypesFactory.eINSTANCE.createRoot();
      created.setId("created by " + name);
      createdObjects.put(name, created);
      notifyObjectCreated(created);
      getUserInteractor().getConfirmationDialogBuilder()
          .message("confirm " + name)
          .startInteraction();
      return ChangePropagationInvocation.succeeded(this, changes, List.of());
    }

    @Override
    public ChangePropagationInvocation propagateChange(EChange<EObject> change,
        EditableCorrespondenceModelView<Correspondence> correspondenceModel,
        ResourceAccess resourceAccess) {
      throw new UnsupportedOperationException("changes are propagated as a whole");
    }
  }

  /** Confirms every interaction without asking anyone. */
  private static class ConfirmingResultProvider implements InteractionResultProvider {
    @Override
    public boolean getConfirmationInteractionResult(
        UserInteractionOptions.WindowModality windowModality, String title, String message,
        String positiveDecisionText, String negativeDecisionText, String cancelDecisionText) {
      return true;
    }

    @Override
    public void getNotificationInteractionResult(
        UserInteractionOptions.WindowModality windowModality, String title, String message,
        String positiveDecisionText, UserInteractionOptions.NotificationType notificationType) {
      // nothing to answer
    }

    @Override
    public String getTextInputInteractionResult(
        UserInteractionOptions.WindowModality windowModality, String title, String message,
        String positiveDecisionText, String cancelDecisionText,
        UserInteractionOptions.InputValidator inputValidator) {
      throw new UnsupportedOperationException();
    }

    @Override
    public int getMultipleChoiceSingleSelectionInteractionResult(
        UserInteractionOptions.WindowModality windowModality, String title, String message,
        String positiveDecisionText, String cancelDecisionText, Iterable<String> choices) {
      throw new UnsupportedOperationException();
    }

    @Override
    public Iterable<Integer> getMultipleChoiceMultipleSelectionInteractionResult(
        UserInteractionOptions.WindowModality windowModality, String title, String message,
        String positiveDecisionText, String cancelDecisionText, Iterable<String> choices) {
      throw new UnsupportedOperationException();
    }
  }

  private record LostObject(String threadName, Object object) {}

  /**
   * Captures the warnings about created objects without resource, which a propagation logs for
   * each created object it collected.
   */
  private static class CapturingAppender extends AbstractAppender {
    private final List<LostObject> lostObjects = new CopyOnWriteArrayList<>();

    CapturingAppender() {
      super("lost-objects", null, null, true, Property.EMPTY_ARRAY);
    }

    @Override
    public void append(LogEvent event) {
      if (event.getMessage().getFormat().startsWith(LOST_OBJECT_WARNING)) {
        lostObjects.add(new LostObject(event.getThreadName(),
            event.getMessage().getParameters()[0]));
      }
    }
  }
}
