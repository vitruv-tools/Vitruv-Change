package tools.vitruv.change.propagation.impl;

import com.google.common.base.Preconditions;
import com.google.common.collect.Iterables;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.jspecify.annotations.NonNull;
import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.uuid.Uuid;
import tools.vitruv.change.composite.description.Annotatable;
import tools.vitruv.change.composite.description.CompositeContainerChange;
import tools.vitruv.change.composite.description.PropagatedChange;
import tools.vitruv.change.composite.description.TransactionalChange;
import tools.vitruv.change.composite.description.VitruviusChange;
import tools.vitruv.change.composite.description.VitruviusChangeFactory;
import tools.vitruv.change.interaction.InteractionResultProvider;
import tools.vitruv.change.interaction.InternalUserInteractor;
import tools.vitruv.change.interaction.UserInteractionBase;
import tools.vitruv.change.interaction.UserInteractionFactory;
import tools.vitruv.change.interaction.UserInteractionListener;
import tools.vitruv.change.propagation.ChangePropagationInvocation;
import tools.vitruv.change.propagation.ChangePropagationMode;
import tools.vitruv.change.propagation.ChangePropagationObserver;
import tools.vitruv.change.propagation.ChangePropagationResult;
import tools.vitruv.change.propagation.ChangePropagationSpecification;
import tools.vitruv.change.propagation.ChangePropagationSpecificationProvider;
import tools.vitruv.change.propagation.ChangePropagationStatus;
import tools.vitruv.change.propagation.ChangeRecordingModelRepository;
import tools.vitruv.change.propagation.EChangeApplicationController;
import tools.vitruv.change.propagation.ModelRepositorySnapshot;
import tools.vitruv.change.propagation.PropagationReport;


/**
 * Propagates changes through the models of a {@link ChangeRecordingModelRepository}
 * using the available {@link ChangePropagationSpecification}s.
 *
 * <p>Each input change is first applied to the repository and then passed to the
 * specifications for its metamodel. Specifications are executed by level: lower
 * levels run first, and higher levels see the input change merged with the changes
 * produced by the lower levels. Whether the resulting changes are propagated
 * further depends on the {@link ChangePropagationMode}.
 */
public class ChangePropagator {

  /**
   * Collects the invocations of the specifications during one run of the propagation. The run is
   * halted as soon as an invocation is not {@link ChangePropagationStatus#SUCCEEDED}.
   */
  private static final class PropagationRun {
    private ChangePropagationResult result = ChangePropagationResult.UNHANDLED;

    private PropagationRun() {}

    private void add(ChangePropagationInvocation invocation) {
      result = result.append(ChangePropagationResult.of(invocation));
    }

    /**
     * Returns true if change propagation can continue, false if a block or abort
     * has occurred.
     *
     * @return boolean
     */
    private boolean halted() {
      return !result.succeeded();
    }
  }

  private static class ChangePropagation implements ChangePropagationObserver,
      UserInteractionListener {
    private final ChangePropagator outer;

    private final TransactionalChangeWithPreviousState sourceChange;

    private final int level;

    private final Function<TransactionalChangeWithPreviousState,
        PropagationResult> lowerLevelPropagation;

    private final ChangePropagator.ChangePropagation previous;

    private final PropagationRun run;

    private final Set<Resource> changedResources = new HashSet<>();

    private final List<EObject> createdObjects = new ArrayList<>();

    private final List<UserInteractionBase> userInteractions = new ArrayList<>();

    private List<PropagatedChange> propagateChange() {
      List<PropagatedChange> result = this.propagateSingleChange(
          this.sourceChange.change(),
          this.sourceChange.previousState());
      if (!this.run.halted()) {
        this.handleObjectsWithoutResource();
      }
      this.changedResources.forEach(it -> it.setModified(true));
      return result;
    }

    private List<PropagatedChange> propagateSingleChange(
        final TransactionalChange<EObject> change,
        final ModelRepositorySnapshot previousState) {
      try (
          ModelRepositorySnapshot currentState =
              outer.changePropagationMode.equals(ChangePropagationMode.SINGLE_STEP)
                  ? null : this.outer.createSnapshotIfUsed()) {
        Preconditions.checkState(!change.getAffectedEObjects().isEmpty(),
            "There are no objects affected by this change:\n%s",
            change);
        final List<TransactionalChangeWithPreviousState> propagationResultChanges
            = propagateChangeWithListeners(change, previousState, currentState);
        if (ChangePropagator.logger.isDebugEnabled()) {
          String path = String.join(" -> ", this.getPropagationPath());
          String changesText = propagationResultChanges.stream()
              .map(c ->
                  String.valueOf(c.change().getAffectedEObjectsMetamodelDescriptors()))
              .collect(Collectors.joining(", "));
          ChangePropagator.logger.debug("Propagated {} -> {{}}", path, changesText);
        }
        if (ChangePropagator.logger.isTraceEnabled()) {
          String resultChangesText = propagationResultChanges.stream()
              .map(r ->
                  "\t" + r.change().getAffectedEObjectsMetamodelDescriptors() + ": " + r)
              .collect(Collectors.joining("\n"));
          ChangePropagator.logger.trace("Result changes:\n{}", resultChangesText);
        }
        change.setUserInteractions(this.userInteractions);
        CompositeContainerChange<EObject> compositeChange = VitruviusChangeFactory.getInstance()
            .createCompositeChange(propagationResultChanges.stream()
                .map(TransactionalChangeWithPreviousState::change)
                .toList());

        final ArrayList<PropagatedChange> resultingChanges = new ArrayList<>();
        resultingChanges.add(new PropagatedChange(change, compositeChange));
        if (!Objects.equals(this.outer.changePropagationMode, ChangePropagationMode.SINGLE_STEP)
            && !this.run.halted()) {
          Iterables.addAll(resultingChanges,
              this.propagateTransitiveChanges(
                propagationResultChanges.stream()
                    .filter(it -> it.change().containsConcreteChange())
                    .toList()));
        }
        return resultingChanges;
      } catch (Exception e) {
        throw new RuntimeException(e);
      }
    }

    private @NonNull List<TransactionalChangeWithPreviousState> propagateChangeWithListeners(
        TransactionalChange<EObject> change,
        ModelRepositorySnapshot previousState,
        ModelRepositorySnapshot currentState) throws Exception {
      final AutoCloseable userInteractorChange = this.installUserInteractorForChange(change);
      this.outer.changePropagationProvider.forEach(it -> it.registerObserver(this));
      this.outer.userInteractor.registerUserInputListener(this);
      List<TransactionalChangeWithPreviousState> propagatedChanges;
      try {
        Set<ChangePropagationSpecification> allSpecs =
            change.getAffectedEObjectsMetamodelDescriptors().stream()
            .flatMap(it -> {
              List<ChangePropagationSpecification> specs =
                  this.outer.changePropagationProvider.getChangePropagationSpecifications(it);
              specs.forEach(s -> {
                s.setUserInteractor(this.outer.userInteractor);
                s.setEChangeApplicationController(this.outer.applicationController);
              });
              return specs.stream();
            })
            .filter(it -> this.outer.changePropagationProvider
                .getChangePropagationSpecificationLevel(it) == this.level)
            .collect(Collectors.toCollection(LinkedHashSet::new));
        propagatedChanges = new ArrayList<>();
        for (ChangePropagationSpecification specification : allSpecs) {
          Iterables.addAll(propagatedChanges,
              this.propagateChangeForChangePropagationSpecification(
                  change, previousState, currentState, specification));
          if (this.run.halted()) {
            break;
          }
        }
      } catch (Exception e) {
        throw new RuntimeException(e);
      } finally {
        this.outer.userInteractor.deregisterUserInputListener(this);
        this.outer.changePropagationProvider.forEach(it -> it.deregisterObserver(this));
        userInteractorChange.close();
      }
      return propagatedChanges;
    }

    private Iterable<PropagatedChange> propagateTransitiveChanges(
        final Iterable<TransactionalChangeWithPreviousState> transitiveChanges) {
      List<TransactionalChangeWithPreviousState> nonEmptyChanges =
          StreamSupport.stream(transitiveChanges.spliterator(), false)
            .filter(it -> it.change().containsConcreteChange())
            .toList();
      List<TransactionalChangeWithPreviousState> nonLeafChanges;
      if (Objects.equals(this.outer.changePropagationMode,
          ChangePropagationMode.TRANSITIVE_EXCEPT_LEAVES)) {
        nonLeafChanges = nonEmptyChanges.stream()
            .filter(it -> this.outer.changePropagationProvider.getChangePropagationSpecifications(
                it.change().getAffectedEObjectsMetamodelDescriptor()).size() > 1)
            .toList();
      } else {
        nonLeafChanges = nonEmptyChanges;
      }
      List<PropagatedChange> result = new ArrayList<>();
      for (int i = 0; i < nonLeafChanges.size() && !this.run.halted(); i++) {
        PropagationResult lowerLevelResult =
            this.lowerLevelPropagation.apply(nonLeafChanges.get(i));
        result.addAll(lowerLevelResult.propagatedChanges());
        if (this.run.halted()) {
          break;
        }
        result.addAll(new ChangePropagator.ChangePropagation(
            this.outer, lowerLevelResult.change(), this.level, this.lowerLevelPropagation, this,
            this.run).propagateChange());
      }
      return result;
    }

    private Iterable<TransactionalChangeWithPreviousState>
        propagateChangeForChangePropagationSpecification(
        final TransactionalChange<EObject> change,
        final ModelRepositorySnapshot previousState,
        final ModelRepositorySnapshot currentState,
        final ChangePropagationSpecification propagationSpecification) {
      final ChangePropagationInvocation[] invocation = new ChangePropagationInvocation[1];
      final Runnable tryPropagation = () -> {
        try {
          invocation[0] = propagationSpecification.propagateChanges(
              change.getEChanges(), change, this.outer.modelRepository.getCorrespondenceModel(),
              this.outer.modelRepository, previousState);
        } catch (RuntimeException e) {
          invocation[0] = ChangePropagationInvocation.failed(
              propagationSpecification, change.getEChanges(), List.of(), e);
        }
      };
      final Iterable<TransactionalChange<EObject>> transitiveChanges =
          this.outer.modelRepository.recordChanges(tryPropagation);
      this.run.add(invocation[0]);
      // consequential changes keep the annotations of the change that caused them
      transitiveChanges.forEach(it -> inheritAnnotations(change, it));
      StreamSupport.stream(transitiveChanges.spliterator(), false)
          .flatMap(it -> it.getAffectedEObjects().stream())
          .map(EObject::eResource)
          .filter(Objects::nonNull)
          .forEach(this.changedResources::add);
      return StreamSupport.stream(transitiveChanges.spliterator(), false).map(it ->
          new TransactionalChangeWithPreviousState(it, currentState)).toList();
    }

    private AutoCloseable installUserInteractorForChange(final VitruviusChange<EObject> change) {
      final Iterable<UserInteractionBase> pastUserInputsFromChange = change.getUserInteractions();
      if (pastUserInputsFromChange != null && pastUserInputsFromChange.iterator().hasNext()) {
        return this.outer.userInteractor.replaceUserInteractionResultProvider(
            (InteractionResultProvider currentProvider) ->
                UserInteractionFactory.instance.createPredefinedInteractionResultProvider(
                    currentProvider, Iterables.toArray(
                        pastUserInputsFromChange,
                        UserInteractionBase.class)));
      } else {
        return () -> {
        };
      }
    }

    private void handleObjectsWithoutResource() {
      List<EObject> objectsWithoutResource = this.createdObjects.stream()
          .filter(it -> it.eResource() == null)
          .toList();
      for (final EObject createdObjectWithoutResource : objectsWithoutResource) {
        Preconditions.checkState(
            !this.outer.modelRepository.getCorrespondenceModel()
                .hasCorrespondences(createdObjectWithoutResource),
            "The object %s is part of a correspondence to %s but not in any resource",
            createdObjectWithoutResource,
            this.outer.modelRepository.getCorrespondenceModel()
                .getCorrespondingEObjects(createdObjectWithoutResource));
        ChangePropagator
            .logger.warn("Object was created but has no correspondence and is thus lost: {}",
                createdObjectWithoutResource);
      }
    }

    @Override
    public void objectCreated(final EObject createdObject) {
      this.createdObjects.add(createdObject);
    }

    @Override
    public void changePropagationStarted(
        final ChangePropagationSpecification specification,
        final EChange<EObject> change) {
      // Intentionally empty: this listener does not need to react when propagation starts.
    }

    @Override
    public void changePropagationStopped(
        final ChangePropagationSpecification specification,
        final EChange<EObject> change) {
      // Intentionally empty: this listener does not need to react when propagation stops.
    }

    @Override
    public void onUserInteractionReceived(final UserInteractionBase interaction) {
      this.userInteractions.add(interaction);
    }

    @Override
    public String toString() {
      return "propagate " + String
          .join(" -> ", this.getPropagationPath()) + ": " + this.sourceChange;
    }

    private Iterable<String> getPropagationPath() {
      if (this.previous == null) {
        return List.of("<input change (level " + this.level + ")> in " + this.sourceChange
            .change().getAffectedEObjectsMetamodelDescriptors());
      } else {
        return Iterables.concat(this.previous.getPropagationPath(),
            List.of(this.sourceChange.change()
                .getAffectedEObjectsMetamodelDescriptors().toString()));
      }
    }

    public ChangePropagation(
        final ChangePropagator outer,
        final TransactionalChangeWithPreviousState sourceChange,
        final int level,
        final Function<TransactionalChangeWithPreviousState, PropagationResult>
            lowerLevelPropagation,
        final ChangePropagator.ChangePropagation previous,
        final PropagationRun run) {
      super();
      this.outer = outer;
      this.sourceChange = sourceChange;
      this.level = level;
      this.lowerLevelPropagation = lowerLevelPropagation;
      this.previous = previous;
      this.run = run;
    }
  }

  private static final Logger logger = LogManager.getLogger(ChangePropagator.class);

  private final ChangeRecordingModelRepository modelRepository;

  private final ChangePropagationSpecificationProvider changePropagationProvider;

  private final InternalUserInteractor userInteractor;

  private final ChangePropagationMode changePropagationMode;

  private final EChangeApplicationController<EObject> applicationController;

  /**
   * Creates a change propagator to which changes can be passed, which are
   * propagated using the given <code>changePropagationProvider</code> and
   * <code>userInteractor</code>.
   * Changes are recorded in the given <code>modelRepository</code> and
   * propagated transitively and cyclic, i.e. with
   * {@link ChangePropagationMode#TRANSITIVE_CYCLIC}.
   */
  public ChangePropagator(
      final ChangeRecordingModelRepository modelRepository,
      final ChangePropagationSpecificationProvider changePropagationProvider,
      final InternalUserInteractor userInteractor) {
    this(modelRepository, changePropagationProvider, userInteractor,
        ChangePropagationMode.TRANSITIVE_CYCLIC);
  }

  /**
   * Creates a change propagator to which changes can be passed, which are
   * propagated using the given <code>changePropagationProvider</code> and
   * <code>userInteractor</code>.
   * Changes are recorded in the given <code>modelRepository</code> and
   * propagated using the given <code>mode</code>.
   */
  public ChangePropagator(
      final ChangeRecordingModelRepository modelRepository,
      final ChangePropagationSpecificationProvider changePropagationProvider,
      final InternalUserInteractor userInteractor,
      final ChangePropagationMode mode) {
    this(modelRepository, changePropagationProvider, userInteractor, mode,
        new DefaultEChangeApplicationController());
  }

  /**
   * Creates a change propagator to which changes can be passed, which are
   * propagated using the given <code>changePropagationProvider</code> and
   * <code>userInteractor</code>.
   * Changes are recorded in the given <code>modelRepository</code> and
   * propagated using the given <code>mode</code>.
   * The change propagation specifications apply the changes they issue themselves through the
   * given <code>applicationController</code>.
   */
  public ChangePropagator(final ChangeRecordingModelRepository modelRepository,
                          final ChangePropagationSpecificationProvider changePropagationProvider,
                          final InternalUserInteractor userInteractor,
                          final ChangePropagationMode mode,
                          final EChangeApplicationController<EObject> applicationController) {
    this.modelRepository = modelRepository;
    this.changePropagationProvider = changePropagationProvider;
    this.userInteractor = userInteractor;
    this.changePropagationMode = mode;
    this.applicationController = applicationController;
  }

  /**
   * Applies, then propagates <code>change</code>
   * through the models in <code>modelRepository</code>.
   *
   * <p>If a specification returns an invocation that is not
   * {@link ChangePropagationStatus#SUCCEEDED}, the propagation halts: no further specification,
   * level, transitive change or transactional change of <code>change</code> is processed. The
   * changes that were already executed stay applied, and nothing is undone. No exception is thrown
   * for this; the {@link PropagationReport} contains the result.
   *
   * @param change - {@link VitruviusChange}
   * @param observers - {@link Iterable} of {@link ChangePropagationObserver}
   * @return - the {@link PropagationReport} with the propagated changes and the
   *     {@link ChangePropagationResult} of the run
   */
  public PropagationReport propagateChangeWithResult(
      final VitruviusChange<Uuid> change,
      final Iterable<ChangePropagationObserver> observers) {
    if (ChangePropagator.logger.isTraceEnabled()) {
      ChangePropagator.logger.trace("Will begin propagation of change :\n\t {}", change);
    }

    this.changePropagationProvider.forEach(spec -> observers.forEach(spec::registerObserver));

    int maximumLevel = this.changePropagationProvider.getMaximumPropagationSpecificationLevel();

    List<PropagatedChange> result = new ArrayList<>();
    final PropagationRun run = new PropagationRun();

    for (TransactionalChange<Uuid> transactionalChange :
        change.getTransactionalChangeSequence()) {
      if (run.halted()) {
        break;
      }
      try (ModelRepositorySnapshot previousState = createSnapshotIfUsed()) {
        TransactionalChange<EObject> resolvedChange =
            (TransactionalChange<EObject>) this.modelRepository.applyChange(transactionalChange);
        // a transactional change inside a composite change also carries the composite's
        // annotations
        inheritAnnotations(change, resolvedChange);

        resolvedChange.getAffectedEObjects().stream()
            .map(EObject::eResource)
            .filter(Objects::nonNull)
            .forEach(it -> it.setModified(true));

        if (ChangePropagator.logger.isTraceEnabled()) {
          ChangePropagator.logger.trace("Will now propagate this input change:\n\t{}",
              resolvedChange);
        }

        TransactionalChangeWithPreviousState changeWithPreviousState
            = new TransactionalChangeWithPreviousState(resolvedChange, previousState);
        result.addAll(
            this.propagateChange(changeWithPreviousState, maximumLevel, run).propagatedChanges());
      }
    }

    this.changePropagationProvider.forEach(spec -> observers.forEach(spec::deregisterObserver));
    return new PropagationReport(result, run.result);
  }

  /**
   * Applies, then propagates <code>change</code>
   * through the models in <code>modelRepository</code>.
   *
   * <p>This is {@link #propagateChangeWithResult} without the report: if a specification failed
   * with an error, the error is rethrown after the propagation halted; a blocked specification
   * only halts the propagation.
   *
   * @param change - {@link VitruviusChange}
   * @param observers - {@link Iterable} of {@link ChangePropagationObserver}
   * @return - {@link List} of {@link PropagatedChange}
   */
  public List<PropagatedChange> propagateChange(
      final VitruviusChange<Uuid> change,
      final Iterable<ChangePropagationObserver> observers) {
    PropagationReport report = propagateChangeWithResult(change, observers);
    if (report.result().status() == ChangePropagationStatus.FAILED) {
      Throwable cause = report.result().cause().orElse(null);
      if (cause instanceof RuntimeException runtimeException) {
        throw runtimeException;
      }
      if (cause instanceof Error error) {
        throw error;
      }
      if (cause != null) {
        throw new RuntimeException(cause);
      }
    }
    return report.propagatedChanges();
  }

  private PropagationResult propagateChange(
      final TransactionalChangeWithPreviousState change, final int level,
      final PropagationRun run) {
    if (level < 0) {
      return new PropagationResult(change, List.of());
    }

    PropagationResult lowerLevelResult = this.propagateChange(change, level - 1, run);
    if (run.halted()) {
      return lowerLevelResult;
    }

    Function<TransactionalChangeWithPreviousState, PropagationResult> lowerLevelPropagation
        = lowerLevelChange -> propagateChange(lowerLevelChange, level - 1, run);

    ChangePropagation propagation = new ChangePropagation(
        this, lowerLevelResult.change(), level, lowerLevelPropagation, null, run);
    List<PropagatedChange> propagatedChanges = propagation.propagateChange();

    List<PropagatedChange> allPropagatedChanges
        = new ArrayList<>(lowerLevelResult.propagatedChanges());
    allPropagatedChanges.addAll(propagatedChanges);

    return new PropagationResult(
        merge(lowerLevelResult.change(), propagatedChanges),
        allPropagatedChanges);
  }

  private static TransactionalChangeWithPreviousState merge(
      TransactionalChangeWithPreviousState change, Iterable<PropagatedChange> propagatedChanges) {
    List<EChange<EObject>> eChanges = new ArrayList<>(change.change().getEChanges());

    for (PropagatedChange propagatedChange : propagatedChanges) {
      eChanges.addAll(propagatedChange.getConsequentialChanges().getEChanges());
    }

    TransactionalChange<EObject> mergedChange =
        VitruviusChangeFactory.getInstance().createTransactionalChange(eChanges);
    inheritAnnotations(change.change(), mergedChange);
    return new TransactionalChangeWithPreviousState(mergedChange, change.previousState());
  }

  /**
   * Creates a snapshot of the model repository if a specification uses the state before a change.
   * Otherwise, returns <code>null</code>, as creating a snapshot copies all models.
   */
  private ModelRepositorySnapshot createSnapshotIfUsed() {
    boolean previousStateUsed = StreamSupport.stream(changePropagationProvider.spliterator(), false)
        .anyMatch(ChangePropagationSpecification::usesPreviousState);
    return previousStateUsed ? modelRepository.createSnapshot() : null;
  }

  /**
   * Copies the annotations of <code>source</code> to <code>target</code>,
   * unless <code>target</code> already has an annotation of the same type.
   */
  private static void inheritAnnotations(Annotatable source, Annotatable target) {
    source.getAnnotations().forEach((type, value) -> {
      if (target.getAnnotation(type).isEmpty()) {
        setAnnotation(target, type, value);
      }
    });
  }

  private static <T> void setAnnotation(Annotatable target, Class<T> type, Object value) {
    target.setAnnotation(type, type.cast(value));
  }
}
