package tools.vitruv.change.composite.recording;

import com.google.common.base.Preconditions;
import com.google.common.collect.Iterables;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import org.eclipse.emf.common.notify.Adapter;
import org.eclipse.emf.common.notify.Notification;
import org.eclipse.emf.common.notify.Notifier;
import org.eclipse.emf.common.util.EList;
import org.eclipse.emf.common.util.TreeIterator;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.InternalEObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.util.EcoreUtil;
import java.util.function.Function;
import java.util.function.BiFunction;
import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.EChangeUtil;
import tools.vitruv.change.atomic.eobject.DeleteEObject;
import tools.vitruv.change.atomic.eobject.EObjectAddedEChange;
import tools.vitruv.change.atomic.eobject.EObjectSubtractedEChange;
import tools.vitruv.change.atomic.feature.reference.UpdateReferenceEChange;
import tools.vitruv.change.composite.description.TransactionalChange;
import tools.vitruv.change.composite.description.VitruviusChangeFactory;

/**
 * Records changes to model elements as a {@link TransactionalChange}.
 * Recording can be started with {@link #beginRecording} and ended with {@link #endRecording}. The recorder assumes
 * that all objects that have been removed from their containment reference without being added to a new containment
 * reference while changes were being recorded have been deleted, resulting in an appropriate delete change.
 * The recorder considers resources being loaded as existing and does thus not produce changes for it.
 * 
 * Does not record changes of the <code>xmi:id</code> tag in an
 * {@code org.eclipse.emf.ecore.xmi.XMLResource} if it is not stored in the element
 * but directly in the <code>Resource</code>.
 */
public class ChangeRecorder implements AutoCloseable {
  private static class NotificationRecorder implements Adapter {
    private final ChangeRecorder outer;

    private final Set<Resource> currentlyLoadingResources = ConcurrentHashMap.newKeySet();

    @Override
    public void notifyChanged(final Notification notification) {
      this.handleAdaptersForResourceAndResourceSetChanges(notification);
      final Iterable<? extends EChange<EObject>> newChanges = this.extractRelevantChanges(notification);
      List<EChange<EObject>> recording = this.outer.activeRecording.get();
      if (recording != null) {
        Iterables.<EChange<EObject>>addAll(recording, newChanges);
      }
    }

    private void handleAdaptersForResourceAndResourceSetChanges(final Notification notification) {
      boolean isResourceSetChange = isResourceSetResourcesChange(notification);

      if (isResourceSetChange) {
        handleResourceSetLoading(notification);
      }

      if (isContainmentChange(notification, isResourceSetChange)) {
        handleInfectionAndDesinfection(notification);
        return;
      }

      if (isResourceIsLoadedChange(notification)) {
        this.finishLoadingResource((Resource) notification.getNotifier());
      }
    }

    private void handleResourceSetLoading(final Notification notification) {
      switch (notification.getEventType()) {
        case Notification.ADD:
          this.startLoadingResource((Resource) notification.getNewValue());
          break;
        case Notification.ADD_MANY:
          ((Iterable<? extends Resource>) notification.getNewValue())
                  .forEach(this::startLoadingResource);
          break;
        default:
          break;
      }
    }

    private void handleInfectionAndDesinfection(final Notification notification) {
      int eventType = notification.getEventType();

      switch (eventType) {
        case Notification.SET:
        case Notification.UNSET:
        case Notification.REMOVE:
          // the old value of unsetting a list is whether it was set, which desinfect ignores
          this.desinfect(notification.getOldValue());
          break;
        case Notification.REMOVE_MANY:
          ((Iterable<?>) notification.getOldValue()).forEach(this::desinfect);
          break;
        default:
          break;
      }

      switch (eventType) {
        case Notification.ADD:
        case Notification.SET:
          this.infect(notification.getNewValue());
          break;
        case Notification.ADD_MANY:
          ((Iterable<?>) notification.getNewValue()).forEach(this::infect);
          break;
        default:
          break;
      }
    }

    private boolean isContainmentChange(
            final Notification notification, final boolean isResourceSetChange) {
      return isContainmentEReference(notification)
              || isResourceContentsChange(notification)
              || isResourceSetChange;
    }

    private boolean isContainmentEReference(final Notification notification) {
      Object feature = notification.getFeature();
      return feature instanceof EReference eReference && eReference.isContainment();
    }

    private boolean isResourceContentsChange(final Notification notification) {
      return notification.getNotifier() instanceof Resource
              && notification.getFeatureID(Resource.class) == Resource.RESOURCE__CONTENTS;
    }

    private boolean isResourceSetResourcesChange(final Notification notification) {
      return notification.getNotifier() instanceof ResourceSet
              && notification.getFeatureID(ResourceSet.class) == ResourceSet.RESOURCE_SET__RESOURCES;
    }

    private boolean isResourceIsLoadedChange(final Notification notification) {
      return notification.getNotifier() instanceof Resource
              && notification.getFeatureID(Resource.class) == Resource.RESOURCE__IS_LOADED;
    }

    private Iterable<? extends EChange<EObject>> extractRelevantChanges(final Notification notification) {
      Iterable<? extends EChange<EObject>> _xifexpression = null;
      if ((this.affectsLoadingResource(notification) || this.affectsUnloadingResource(notification))) {
        _xifexpression = List.of();
      } else {
        NotificationInfo _notificationInfo = new NotificationInfo(notification);
        _xifexpression = this.outer.converter.convert(_notificationInfo);
      }
      final Iterable<? extends EChange<EObject>> changes = _xifexpression;
      boolean _isEmpty = Iterables.isEmpty(changes);
      boolean _not = (!_isEmpty);
      if (_not) {
        final Consumer<EChange<EObject>> _function = (EChange<EObject> it) -> {
          boolean _matched = false;
          if (it instanceof EObjectAddedEChange) {
            _matched=true;
            EObject _newValue = ((EObjectAddedEChange<EObject>)it).getNewValue();
            if (_newValue != null) {
              this.outer.existingObjects.add(_newValue);
            }
            boolean _matched_1 = false;
            if (it instanceof UpdateReferenceEChange) {
              _matched_1=true;
              EObject _affectedElement = ((UpdateReferenceEChange<EObject>)it).getAffectedElement();
              if (_affectedElement != null) {
                this.outer.existingObjects.add(_affectedElement);
              }
            }
          }
        };
        changes.forEach(_function);
      }
      return changes;
    }

    private void startLoadingResource(final Resource resource) {
      this.currentlyLoadingResources.add(resource);
    }

    private void finishLoadingResource(final Resource resource) {
      this.currentlyLoadingResources.remove(resource);
      final Function<Notifier, Boolean> _function = (Notifier it) -> {
        boolean _xblockexpression = false;
        {
          if ((it instanceof EObject)) {
            this.outer.existingObjects.add(((EObject)it));
          }
          _xblockexpression = this.outer.addAdapter(it);
        }
        return Boolean.valueOf(_xblockexpression);
      };
      ChangeRecorder.recursively(resource, _function);
    }

    private boolean affectsLoadingResource(final Notification notification) {
      EObject _xifexpression = null;
      Object _newValue = notification.getNewValue();
      if ((_newValue instanceof EObject)) {
        Object _newValue_1 = notification.getNewValue();
        _xifexpression = ((EObject) _newValue_1);
      } else {
        _xifexpression = null;
      }
      final EObject newEObject = _xifexpression;
      boolean _and = false;
      Resource _eResource = null;
      if (newEObject!=null) {
        _eResource=newEObject.eResource();
      }
      boolean _tripleNotEquals = (_eResource != null);
      if (!_tripleNotEquals) {
        _and = false;
      } else {
        boolean _contains = this.currentlyLoadingResources.contains(newEObject.eResource());
        _and = _contains;
      }
      return _and;
    }

    private boolean affectsUnloadingResource(final Notification notification) {
      Object _notifier = notification.getNotifier();
      if ((_notifier instanceof Resource)) {
        Object _notifier_1 = notification.getNotifier();
        final Resource resource = ((Resource) _notifier_1);
        final ResourceSet resourceSet = resource.getResourceSet();
        return (((!resource.isLoaded()) && (resourceSet != null)) && 
          resourceSet.getURIConverter().exists(resource.getURI(), Map.of()));
      } else {
        return false;
      }
    }

    private void infect(final Object newValue) {
      if (((Notifier) newValue)!=null) {
        final Function<Notifier, Boolean> _function = (Notifier it) -> {
          boolean _xblockexpression = false;
          {
            this.outer.toDesinfect.get().remove(it);
            _xblockexpression = this.outer.addAdapter(it);
          }
          return Boolean.valueOf(_xblockexpression);
        };
        ChangeRecorder.recursively(((Notifier) newValue), _function);
      }
    }

    private boolean desinfect(final Object oldValue) {
      boolean _xifexpression = false;
      if ((oldValue instanceof Notifier)) {
        _xifexpression = this.outer.toDesinfect.get().add(((Notifier) oldValue));
      }
      return _xifexpression;
    }

    @Override
    public Notifier getTarget() {
      return null;
    }

    @Override
    public boolean isAdapterForType(final Object type) {
      return false;
    }

    @Override
    public void setTarget(final Notifier newTarget) {
      // Intentionally empty: this recorder does not track a single adapter target
      // (getTarget() always returns null). It is attached to and detached from notifiers
      // explicitly by the enclosing ChangeRecorder, so EMF's target callback needs no action.
    }

    public NotificationRecorder(final ChangeRecorder outer) {
      super();
      this.outer = outer;
    }
  }

  private final ChangeRecorder.NotificationRecorder recordingAdapter = new ChangeRecorder.NotificationRecorder(this);

  /*
   * Recording is per thread: EMF delivers notifications synchronously on the thread that changes
   * the model, so the changes of concurrent change propagations, each confined to one thread, are
   * recorded separately. The sets of registered and existing objects are shared.
   */
  private final Set<Notifier> rootObjects = ConcurrentHashMap.newKeySet();

  /** The changes recorded so far on the current thread, or {@code null} if it does not record. */
  private final ThreadLocal<List<EChange<EObject>>> activeRecording = new ThreadLocal<>();

  /** The changes of the last recording finished on the current thread. */
  private final ThreadLocal<List<EChange<EObject>>> lastRecordedChanges =
      ThreadLocal.withInitial(List::of);

  private volatile boolean disposed = false;

  private final NotificationToEChangeConverter converter;

  private final Set<EObject> existingObjects = ConcurrentHashMap.newKeySet();

  /**
   * The elements detached on the current thread, whose adapters are removed when the thread starts
   * its next recording, so that no thread walks a subtree another thread is changing.
   */
  private final ThreadLocal<Set<Notifier>> toDesinfect = ThreadLocal.withInitial(HashSet::new);

  private final ResourceSet resourceSet;

  public ChangeRecorder(final ResourceSet resourceSet) {
    this.resourceSet = resourceSet;
    final BiFunction<EObject, EObject, Boolean> _function = (EObject affectedObject, EObject addedObject) -> {
      return Boolean.valueOf(this.isCreateChange(affectedObject, addedObject));
    };
    NotificationToEChangeConverter _notificationToEChangeConverter = new NotificationToEChangeConverter(_function);
    this.converter = _notificationToEChangeConverter;
  }

  private boolean isCreateChange(final EObject affectedObject, final EObject addedObject) {
    boolean create = ((addedObject != null) && (!this.existingObjects.contains(addedObject)));
    create = (create && (((addedObject.eResource() == null) || (affectedObject == null)) || 
      Objects.equals(addedObject.eResource(), affectedObject.eResource())));
    if (create) {
      this.existingObjects.add(addedObject);
    }
    return create;
  }

  /**
   * Add the given elements and all its contained elements ({@link Resource}s, {@link EObject}s) to the recorder.
   * 
   * @param notifier - the {@link Notifier} to add the recorder to
   * @throws IllegalStateException if the recorder is already disposed
   */
  public void addToRecording(final Notifier notifier) {
    this.checkNotDisposed();
    Preconditions.<Notifier>checkNotNull(notifier, "notifier");
    Preconditions.checkArgument(this.isInOurResourceSet(notifier), 
      "cannot record changes in a different resource set!");
    boolean _add = this.rootObjects.add(notifier);
    if (_add) {
      final Function<Notifier, Boolean> _function = (Notifier it) -> {
        boolean _xblockexpression = false;
        {
          if ((it instanceof EObject)) {
            this.existingObjects.add(((EObject)it));
          }
          _xblockexpression = this.addAdapter(it);
        }
        return Boolean.valueOf(_xblockexpression);
      };
      ChangeRecorder.recursively(notifier, _function);
    }
  }

  /**
   * Removes the given elements and all its contained elements (resources, EObjects) from the recorder.
   * @param notifier - the {@link Notifier} to remove the recorder from
   */
  public void removeFromRecording(final Notifier notifier) {
    this.checkNotDisposed();
    Preconditions.<Notifier>checkNotNull(notifier, "notifier");
    this.rootObjects.remove(notifier);
    final Function<Notifier, Boolean> _function = (Notifier it) -> {
      return Boolean.valueOf(this.removeAdapter(it));
    };
    ChangeRecorder.recursively(notifier, _function);
  }

  /**
   * Starts recording changes on the registered elements.
   * Elements that were removed from the recorded models since the last recording started, also
   * while not recording, are treated as deleted if they were not added again and are not in any
   * resource anymore. The recorder stops recording and forgets them, and if one of them is added
   * again later, it is recorded as created. This does not apply to elements passed to
   * {@link #addToRecording} and their contents, which stay recorded until
   * {@link #removeFromRecording} is called.
   */
  public List<EChange<EObject>> beginRecording() {
    List<EChange<EObject>> _xblockexpression = null;
    {
      this.checkNotDisposed();
      Preconditions.checkState((!this.isRecording()), "This recorder is already recording!");
      Set<Notifier> detached = this.toDesinfect.get();
      for (final Notifier removed : detached) {
        // another thread may have attached an element again after this thread detached it
        if (!this.isStillDetached(removed)) {
          continue;
        }
        // The contents walked with an element are in a resource exactly if the element is.
        final boolean deleted = removed instanceof EObject eObject && eObject.eResource() == null;
        ChangeRecorder.recursively(removed,
            deleted ? this::stopRecordingDeleted : this::removeAdapter);
      }
      detached.clear();
      ArrayList<EChange<EObject>> _arrayList = new ArrayList<EChange<EObject>>();
      this.activeRecording.set(_arrayList);
      _xblockexpression = _arrayList;
    }
    return _xblockexpression;
  }

  @Override
  public void close() {
    this.disposed = true;
    this.activeRecording.remove();
    this.lastRecordedChanges.remove();
    this.toDesinfect.remove();
    final Set<Notifier> rootCopy = Set.<Notifier>copyOf(this.rootObjects);
    this.rootObjects.clear();
    this.existingObjects.clear();
    final Consumer<Notifier> _function = (Notifier it) -> {
      final Function<Notifier, Boolean> _function_1 = (Notifier it_1) -> {
        return Boolean.valueOf(this.removeAdapter(it_1));
      };
      ChangeRecorder.recursively(it, _function_1);
    };
    rootCopy.forEach(_function);
  }

  private void checkNotDisposed() {
    Preconditions.checkState((!this.disposed), "This recorder has already been disposed!");
  }

  /**
   * Ends recording changes on the registered elements.
   * All elements that were removed from their container and not inserted into another one
   * are treated as deleted and a delete change is created for them, inserted right after
   * the change describing the removal from the container.
   */
  public TransactionalChange<EObject> endRecording() {
    this.checkNotDisposed();
    List<EChange<EObject>> recordedChanges = this.activeRecording.get();
    Preconditions.checkState(recordedChanges != null, "This recorder is not recording");
    this.activeRecording.remove();
    this.lastRecordedChanges.set(
        List.<EChange<EObject>>copyOf(this.postprocessRemovals(recordedChanges)));
    return this.getChange();
  }

  /**
   * Creates {@link DeleteEObject} changes for every element implicitly deleted in the change
   * sequence and all of its contained elements. The delete changes are appended at the end
   * of the list. Contained elements are deleted before their container, each preceded by the
   * change removing it from its container.
   */
  private List<EChange<EObject>> postprocessRemovals(final List<EChange<EObject>> changes) {
    if (changes.isEmpty()) {
      return changes;
    }
    final Set<EObject> removedElements = findRemovedElements(changes);
    if (!removedElements.isEmpty()) {
      appendDeleteChanges(changes, removedElements);
    }
    return changes;
  }

  private static Set<EObject> findRemovedElements(final List<EChange<EObject>> changes) {
    // insertion-ordered, so that delete changes come in the same order in every run
    final Set<EObject> removedElements = new LinkedHashSet<>();
    for (final EChange<EObject> eChange : changes) {
      if (eChange instanceof EObjectSubtractedEChange
          && EChangeUtil.isContainmentRemoval(eChange)) {
        removedElements.add(((EObjectSubtractedEChange<EObject>) eChange).getOldValue());
      }
      if (eChange instanceof EObjectAddedEChange
          && EChangeUtil.isContainmentInsertion(eChange)) {
        removedElements.remove(((EObjectAddedEChange<EObject>) eChange).getNewValue());
      }
    }
    return removedElements;
  }

  private void appendDeleteChanges(final List<EChange<EObject>> changes,
      final Set<EObject> removedElements) {
    final Map<EObject, Iterable<EObject>> allElementsToDelete = new LinkedHashMap<>();
    final Set<EObject> collectedElements = new HashSet<>();
    for (final EObject element : removedElements) {
      if (collectedElements.contains(element) || isRootOfOwnResource(element)) {
        continue;
      }
      final List<EObject> elementsToDelete = collectContainedElements(element);
      java.util.Collections.reverse(elementsToDelete);
      for (final EObject child : elementsToDelete) {
        allElementsToDelete.remove(child);
      }
      elementsToDelete.add(element);
      collectedElements.addAll(elementsToDelete);
      allElementsToDelete.put(element, elementsToDelete);
    }
    final List<EChange<EObject>> deleteChanges = new ArrayList<>();
    // the model is not modified here, so each index is looked up in the unchanged lists
    final Map<EObject, Integer> indicesInContainer = new HashMap<>();
    for (final Map.Entry<EObject, Iterable<EObject>> entry : allElementsToDelete.entrySet()) {
      for (final EObject it : entry.getValue()) {
        // the removed element itself already left its container in a recorded change,
        // contained elements have to be removed from their containers before being deleted
        if (it != entry.getKey()) {
          deleteChanges.add(this.converter.createRemoveFromContainerChange(
              it, indexInContainer(it, indicesInContainer)));
        }
        // elements in their own resource (cross-resource containment) survive the deletion
        if (!isRootOfOwnResource(it)) {
          deleteChanges.add(this.converter.createDeleteChange(it));
        }
      }
    }
    Iterables.<EChange<EObject>>addAll(changes, deleteChanges);
  }

  /**
   * Returns the index of the given element in its many-valued containment reference, or -1 if
   * that reference is single-valued. Indexes the whole list on the first lookup in it, so that
   * looking up all elements of a list takes linear instead of quadratic time.
   */
  private static int indexInContainer(final EObject element,
      final Map<EObject, Integer> indicesInContainer) {
    final EReference containmentFeature = element.eContainmentFeature();
    if (!containmentFeature.isMany()) {
      return -1;
    }
    final Integer knownIndex = indicesInContainer.get(element);
    if (knownIndex != null) {
      return knownIndex;
    }
    final List<?> siblings = (List<?>) element.eContainer().eGet(containmentFeature);
    for (int index = 0; index < siblings.size(); index++) {
      indicesInContainer.put((EObject) siblings.get(index), index);
    }
    return indicesInContainer.get(element);
  }

  /**
   * Collects all elements contained in the given one in pre-order. Elements that are a root of
   * their own resource are included, but not their contents, as they are not deleted together
   * with their container.
   */
  private static List<EObject> collectContainedElements(final EObject element) {
    final List<EObject> containedElements = new ArrayList<>();
    final TreeIterator<EObject> iterator = element.eAllContents();
    while (iterator.hasNext()) {
      final EObject containedElement = iterator.next();
      containedElements.add(containedElement);
      if (isRootOfOwnResource(containedElement)) {
        iterator.prune();
      }
    }
    return containedElements;
  }

  /** Returns whether the given detached element is still outside the recorded resource set. */
  private boolean isStillDetached(final Notifier notifier) {
    if (notifier instanceof EObject element) {
      return element.eResource() == null
          || !Objects.equals(element.eResource().getResourceSet(), this.resourceSet);
    }
    if (notifier instanceof Resource resource) {
      return !Objects.equals(resource.getResourceSet(), this.resourceSet);
    }
    return true;
  }

  private static boolean isRootOfOwnResource(final EObject element) {
    return ((InternalEObject) element).eDirectResource() != null;
  }

  public TransactionalChange<EObject> getChange() {
    TransactionalChange<EObject> _xblockexpression = null;
    {
      this.checkNotDisposed();
      Preconditions.checkState((!this.isRecording()), "This recorder is still recording!");
      _xblockexpression = VitruviusChangeFactory.getInstance()
          .<EObject>createTransactionalChange(this.lastRecordedChanges.get());
    }
    return _xblockexpression;
  }

  /**
   * Returns whether this recorder records on the current thread. Recordings of different threads
   * are independent: each thread gets the changes it made between its calls of
   * {@link #beginRecording()} and {@link #endRecording()}.
   */
  public boolean isRecording() {
    return this.activeRecording.get() != null;
  }

  private static void _recursively(final ResourceSet resourceSet, final Function<Notifier, Boolean> action) {
    Boolean _apply = action.apply(resourceSet);
    if ((_apply).booleanValue()) {
      final Consumer<Resource> _function = (Resource it) -> {
        ChangeRecorder.recursively(it, action);
      };
      resourceSet.getResources().forEach(_function);
    }
  }

  private static void _recursively(final Resource resource, final Function<Notifier, Boolean> action) {
    Boolean _apply = action.apply(resource);
    if ((_apply).booleanValue()) {
      final Consumer<EObject> _function = (EObject it) -> {
        ChangeRecorder.recursively(it, action);
      };
      resource.getContents().forEach(_function);
    }
  }

  private static void _recursively(final EObject object, final Function<Notifier, Boolean> action) {
    Boolean _apply = action.apply(object);
    if ((_apply).booleanValue()) {
      for (final TreeIterator<Notifier> properContents = EcoreUtil.<Notifier>getAllProperContents(object, true); properContents.hasNext();) {
        Boolean _apply_1 = action.apply(properContents.next());
        boolean _not = (!(_apply_1).booleanValue());
        if (_not) {
          properContents.prune();
        }
      }
    }
  }

  private boolean removeAdapter(final Notifier notifier) {
    return ((!this.rootObjects.contains(notifier)) && notifier.eAdapters().remove(this.recordingAdapter));
  }

  /**
   * Stops recording a deleted element and forgets it, so that it can be garbage collected.
   * Elements added to the recording explicitly stay recorded.
   *
   * @return whether recording the element was stopped, i.e., whether its contents have to be
   *     handled too
   */
  private boolean stopRecordingDeleted(final Notifier notifier) {
    if (!this.removeAdapter(notifier)) {
      return false;
    }
    if (notifier instanceof EObject) {
      this.existingObjects.remove(notifier);
    }
    return true;
  }

  private boolean addAdapter(final Notifier notifier) {
    boolean _xblockexpression = false;
    {
      final EList<Adapter> eAdapters = notifier.eAdapters();
      _xblockexpression = ((!eAdapters.contains(this.recordingAdapter)) && eAdapters.add(this.recordingAdapter));
    }
    return _xblockexpression;
  }

  private boolean isInOurResourceSet(final Notifier notifier) {
    if (notifier == null) {
      return true;
    }
    if (notifier instanceof EObject) {
      return this.isInOurResourceSet(((EObject) notifier).eResource());
    }
    if (notifier instanceof Resource) {
      return this.isInOurResourceSet(((Resource) notifier).getResourceSet());
    }
    if (notifier instanceof ResourceSet) {
      return Objects.equals(notifier, this.resourceSet);
    }

    String simpleName = notifier.getClass().getSimpleName();
    String message = ("Unexpected notifier type: " + simpleName);
    throw new IllegalStateException(message);
  }
  private static void recursively(final Notifier object, final Function<Notifier, Boolean> action) {
    if (object instanceof EObject
         && action != null) {
      _recursively((EObject)object, action);
      return;
    } else if (object instanceof Resource
         && action != null) {
      _recursively((Resource)object, action);
      return;
    } else if (object instanceof ResourceSet
         && action != null) {
      _recursively((ResourceSet)object, action);
      return;
    } else {
      throw new IllegalArgumentException("Unhandled parameter types: " +
        Arrays.<Object>asList(object, action).toString());
    }
  }
}
