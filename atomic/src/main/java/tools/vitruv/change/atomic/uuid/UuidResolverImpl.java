package tools.vitruv.change.atomic.uuid;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.base.Preconditions.checkState;
import static edu.kit.ipd.sdq.commons.util.org.eclipse.emf.common.util.URIUtil.isPathmap;
import static edu.kit.ipd.sdq.commons.util.org.eclipse.emf.ecore.resource.ResourceSetUtil.getOrCreateResource;

import com.google.common.collect.BiMap;
import com.google.common.collect.HashBiMap;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.attribute.BasicFileAttributes;
import java.nio.file.attribute.FileTime;
import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.eclipse.emf.common.util.TreeIterator;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.InternalEObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.util.EcoreUtil;
import tools.vitruv.change.atomic.hid.HierarchicalId;
import tools.vitruv.change.atomic.hid.ObjectResolutionUtil;
import tools.vitruv.change.atomic.hid.internal.HierarchicalIdCalculator;
import tools.vitruv.change.atomic.hid.internal.IdPathSnapshot;
import tools.vitruv.change.atomic.resolve.ElementRemovalTracker;

/**
 * A UUID resolver manages the mapping of {@link org.eclipse.emf.ecore.EObject} to UUIDs within one
 * resource set. UUIDs are used to uniquely identify an element in changes, independent of the
 * location within a resource set and the actual resource set instance.
 *
 * <p>The resolver can be used from several threads: its operations synchronize on the resolver,
 * and each thread has its own transaction (see {@link #endTransaction()} and {@link
 * ElementRemovalTracker}).
 */
class UuidResolverImpl implements UuidResolver {
  private static final Logger LOGGER = LogManager.getLogger(UuidResolverImpl.class);
  private static final String NON_READONLY_PREFIX = "ord_";

  private static final String SERIALIZATION_SEPARATOR = "|";

  private final ResourceSet resourceSet;
  private final BiMap<EObject, Uuid> eObjectToUuid = HashBiMap.create();
  private final ElementRemovalTracker removalTracker;

  /**
   * What {@link #storeAtUri} wrote last, or {@code null} if the file may not contain the current
   * mapping. Every change of {@link #eObjectToUuid} must reset it.
   */
  private StoredMapping storedMapping;

  public UuidResolverImpl(ResourceSet resourceSet) {
    checkArgument(resourceSet != null, "Resource set may not be null");
    this.resourceSet = resourceSet;
    this.removalTracker = new ElementRemovalTracker(resourceSet);
  }

  @Override
  public synchronized boolean hasUuid(EObject eObject) {
    // like getUuid, elements of read-only resources have a UUID without being registered
    return getUuidOrNull(eObject) != null;
  }

  @Override
  public synchronized Uuid getUuid(EObject eObject) throws IllegalStateException {
    Uuid uuid = getUuidOrNull(eObject);
    checkState(uuid != null, "no UUID could be found for EObject: %s", eObject);
    return uuid;
  }

  @Override
  public synchronized boolean hasEObject(Uuid uuid) {
    return getEObjectOrNull(uuid) != null;
  }

  @Override
  public synchronized EObject getEObject(Uuid uuid) throws IllegalStateException {
    EObject eObject = getEObjectOrNull(uuid);
    checkState(eObject != null, "no EObject could be found for UUID: %s", uuid);
    return eObject;
  }

  @Override
  public synchronized void registerEObject(Uuid uuid, EObject eObject)
      throws IllegalStateException {
    checkState(uuid != null, "uuid must not be null");
    checkState(eObject != null, "object must not be null");
    if (eObject.eResource() != null && eObject.eResource().getResourceSet() != null) {
      checkState(
          eObject.eResource().getResourceSet() == resourceSet,
          "element %s is contained in wrong resource set",
          eObject);
    }
    checkState(
        eObjectToUuid.getOrDefault(eObject, uuid).equals(uuid),
        "element %s is already registered for UUID %s",
        eObject,
        eObjectToUuid.get(eObject));
    checkState(
        eObjectToUuid.inverse().getOrDefault(uuid, eObject).equals(eObject),
        "UUID %s is already registered for element %s, was trying to register %s",
        uuid,
        eObjectToUuid.inverse().get(uuid),
        eObject);
    if (isReadOnlyEObject(eObject)) {
      Uuid expectedUuid = getUuidForReadOnlyEObject(eObject);
      checkState(
          uuid.equals(expectedUuid),
          "read-only object %s must be registered for UUID %s but was %s",
          eObject,
          expectedUuid,
          uuid);
      return;
    }
    if (LOGGER.isTraceEnabled()) {
      LOGGER.trace("Adding UUID {} for EObject: {}", uuid, eObject);
    }
    storedMapping = null;
    eObjectToUuid.put(eObject, uuid);
    removalTracker.touch(eObject);
  }

  @Override
  public synchronized void unregisterEObject(Uuid uuid, EObject eObject)
      throws IllegalStateException {
    checkState(uuid != null, "uuid must not be null");
    checkState(eObject != null, "object must not be null");
    checkState(
        uuid.equals(eObjectToUuid.get(eObject)),
        "trying to unregister element %s but is not registered for uuid %s",
        eObject,
        uuid);
    storedMapping = null;
    eObjectToUuid.remove(eObject);
    // Its contents must have been unregistered as well, which the end of the transaction checks.
    removalTracker.touch(eObject);
  }

  @Override
  public synchronized Uuid generateUuid(EObject eObject) {
    checkState(!eObject.eIsProxy(), "Cannot generate UUID for proxy object %s", eObject);
    if (isReadOnlyEObject(eObject)) {
      return getUuidForReadOnlyEObject(eObject);
    }
    return new Uuid(NON_READONLY_PREFIX + EcoreUtil.generateUUID());
  }

  @Override
  public Resource getResource(URI uri) {
    return getOrCreateResource(resourceSet, uri);
  }

  /**
   * {@inheritDoc}
   *
   * <p>Transactions are per thread: only the elements handled on the calling thread are checked
   * and forgotten, and removed roots only while no other thread has an open transaction (see
   * {@link ElementRemovalTracker}).
   */
  @Override
  public synchronized void endTransaction() {
    // Only elements that may have left the resource set can have become dangling.
    for (EObject object : removalTracker.getElementsThatMayHaveLeft()) {
      if (eObjectToUuid.containsKey(object)) {
        checkState(object.eResource() != null, "dangling object %s detected", object);
        checkState(
            object.eResource().getResourceSet() == resourceSet,
            "object %s is contained in wrong resource set",
            object);
      }
    }
    removalTracker.endTransaction();
  }

  @Override
  public synchronized void resolveResources(
      Map<Resource, Resource> sourceToTargetResourceMapping, UuidResolver targetUuidResolver) {
    checkState(
        sourceToTargetResourceMapping != null,
        "source to target resource mapping must not be null");
    checkState(targetUuidResolver != null, "target UUID resolver must not be null");
    if (sourceToTargetResourceMapping.isEmpty()) {
      return;
    }
    sourceToTargetResourceMapping
        .keySet()
        .forEach(
            resource ->
                checkState(
                    resource.getResourceSet() == resourceSet,
                    "trying to unresolve resource %s from different resource set",
                    resource));
    ResourceSet targetResourceSet =
        sourceToTargetResourceMapping.values().iterator().next().getResourceSet();
    sourceToTargetResourceMapping
        .values()
        .forEach(
            resource ->
                checkState(
                    resource.getResourceSet() == targetResourceSet,
                    "trying to resolve resource %s from different resource set",
                    resource));
    Map<Uuid, HierarchicalId> uuidToIdMapping =
        generateUuidToIdMapping(
            sourceToTargetResourceMapping.keySet(), new HierarchicalIdCalculator());
    applyUuidToIdMapping(
        uuidToIdMapping, targetUuidResolver, targetResourceSet, sourceToTargetResourceMapping);
  }

  @Override
  public synchronized Map<Uuid, HierarchicalId> getUuidToIdMapping() {
    return generateUuidToIdMapping(null, new HierarchicalIdCalculator());
  }

  @Override
  public synchronized void loadFromMapping(Map<Uuid, HierarchicalId> uuidToIdMapping) {
    checkState(
        eObjectToUuid.isEmpty(),
        "trying to load a UUID mapping but the resolver contained already some UUIDs");
    applyUuidToIdMapping(uuidToIdMapping, this, resourceSet, null);
  }

  @Override
  public synchronized void loadFromUri(URI uri) throws IOException {
    checkState(
        eObjectToUuid.isEmpty(),
        "trying to load stored UUID resolver configuration but contained already some UUIDs");
    checkState(uri.isFile(), "Loading UUID resolver requires a file uri but was %s", uri);
    File file = new File(uri.toFileString());
    if (!file.exists()) {
      return;
    }
    Map<Uuid, HierarchicalId> uuidToIdMapping = new HashMap<>();
    try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
      String line = reader.readLine();
      while (line != null) {
        String[] components = line.split("\\" + SERIALIZATION_SEPARATOR);
        checkState(
            components.length == 2,
            "invalid UUID resolver serialization (line %s) found at %s",
            line,
            uri);
        uuidToIdMapping.put(new Uuid(components[0]), new HierarchicalId(components[1]));
        line = reader.readLine();
      }
    }
    applyUuidToIdMapping(uuidToIdMapping, this, resourceSet, null);
  }

  @Override
  public synchronized void storeAtUri(URI uri) throws IOException {
    checkState(uri.isFile(), "Storing UUID resolver requires a file uri but was %s", uri);
    File file = new File(uri.toFileString());
    if (isStoredAsIs(uri, file)) {
      return;
    }
    // if calculating or writing fails, the next store writes the file again
    storedMapping = null;
    IdPathSnapshot idPaths = new IdPathSnapshot();
    Map<Uuid, HierarchicalId> uuidToIdMapping =
        generateUuidToIdMapping(null, new HierarchicalIdCalculator(idPaths));
    try (FileWriter writer = new FileWriter(file)) {
      for (var entry : uuidToIdMapping.entrySet()) {
        String uuid = entry.getKey().getRawValue();
        String id = entry.getValue().getId();
        writer.write(uuid + SERIALIZATION_SEPARATOR + id);
        writer.write(System.lineSeparator());
      }
    }
    BasicFileAttributes attributes = readAttributes(file);
    if (attributes != null) {
      storedMapping =
          new StoredMapping(uri, attributes.size(), attributes.lastModifiedTime(), idPaths);
    }
  }

  /**
   * Returns whether the file at the given URI still contains the current mapping: the last store
   * of this resolver wrote it, it still has the size and modification time it had then, no element
   * was registered or unregistered since, and the IDs of the registered elements are the same.
   */
  private boolean isStoredAsIs(URI uri, File file) {
    if (storedMapping == null || !storedMapping.uri().equals(uri)) {
      return false;
    }
    BasicFileAttributes attributes = readAttributes(file);
    return attributes != null
        && attributes.isRegularFile()
        && attributes.size() == storedMapping.size()
        && attributes.lastModifiedTime().equals(storedMapping.lastModified())
        && storedMapping.idPaths().isUnchanged();
  }

  /** Returns the attributes of the given file, or {@code null} if they cannot be read. */
  private static BasicFileAttributes readAttributes(File file) {
    try {
      return Files.readAttributes(file.toPath(), BasicFileAttributes.class);
    } catch (IOException | InvalidPathException e) {
      return null;
    }
  }

  private Uuid getUuidOrNull(EObject eObject) {
    if (isReadOnlyEObject(eObject)) {
      return getUuidForReadOnlyEObject(eObject);
    }
    Uuid uuid = eObjectToUuid.get(eObject);
    if (uuid != null) {
      removalTracker.touch(eObject);
    }
    return uuid;
  }

  private Uuid getUuidForReadOnlyEObject(EObject eObject) {
    URI proxyURI = ((InternalEObject) eObject).eProxyURI();
    Resource resource = eObject.eResource();

    if (proxyURI == null && resource != null) {
      URI uri = resource.getURI();
      String uriFragment = ObjectResolutionUtil.getHierarchicUriFragment(eObject);
      uri = uri == null ? URI.createURI("#" + uriFragment) : uri.appendFragment(uriFragment);
      return new Uuid(uri.toString());
    }

    return new Uuid(EcoreUtil.getURI(eObject).toString());
  }

  private EObject getEObjectOrNull(Uuid uuid) {
    if (isReadOnlyUuid(uuid)) {
      return getEObjectForReadOnlyUuid(uuid);
    }
    EObject eObject = eObjectToUuid.inverse().get(uuid);
    removalTracker.touch(eObject);
    return eObject;
  }

  private EObject getEObjectForReadOnlyUuid(Uuid uuid) {
    URI uri = URI.createURI(uuid.getRawValue());
    return uri.hasFragment() ? resourceSet.getEObject(uri, true) : null;
  }

  private boolean isReadOnlyEObject(EObject eObject) {
    Resource resource = eObject.eResource();
    return resource != null
        && resource.getURI() != null
        && (isReadOnlyUri(resource.getURI()) || isRegisteredPackageResource(resource));
  }

  /**
   * Returns whether the given resource is not one of the resource set but the resource of a package
   * registered for its URI in the package registry of the resource set, which delegates to the
   * global registry. This holds for generated packages, whose resource URI is their namespace URI.
   * The resource set resolves the URIs of such elements through that registry.
   */
  private boolean isRegisteredPackageResource(Resource resource) {
    if (resource.getResourceSet() == resourceSet) {
      return false;
    }
    EPackage ePackage = resourceSet.getPackageRegistry().getEPackage(resource.getURI().toString());
    return ePackage != null && ePackage.eResource() == resource;
  }

  private boolean isReadOnlyUri(URI uri) {
    return isPathmap(uri) || uri.isArchive();
  }

  private boolean isReadOnlyUuid(Uuid uuid) {
    return !uuid.getRawValue().startsWith(NON_READONLY_PREFIX);
  }

  /**
   * Creates a mapping from UUIDs to hierarchical IDs. If a <code>resourcesFilter</code> is
   * provided, only {@link EObject}s contained in those resources are considered for creating the
   * mapping. If <code>resourcesFilter</code> is <code>null</code>, all {@link EObject}s registered
   * in the resolver are considered.
   *
   * @param resourcesFilter is the filter for the resources to consider, or <code>null</code> if all
   *     resources shall be considered.
   * @param idCalculator calculates the hierarchical IDs.
   */
  private Map<Uuid, HierarchicalId> generateUuidToIdMapping(
      Collection<Resource> resourcesFilter, HierarchicalIdCalculator idCalculator) {
    Map<Uuid, HierarchicalId> uuidToIdMapping = new HashMap<>();
    if (resourcesFilter != null) {
      // goes over the contents of the filtered resources instead of all registered elements
      for (Resource resource : resourcesFilter) {
        addUuidToIdMappingOfResource(resource, idCalculator, uuidToIdMapping);
      }
      return uuidToIdMapping;
    }
    for (var entry : eObjectToUuid.entrySet()) {
      EObject eObject = entry.getKey();
      checkState(
          eObject.eResource() != null && eObject.eResource().getResourceSet() != null,
          "trying to unresolve dangling EObject %s",
          eObject);
      HierarchicalId id = idCalculator.getId(eObject);
      Uuid uuid = entry.getValue();
      uuidToIdMapping.put(uuid, id);
    }
    return uuidToIdMapping;
  }

  /**
   * Adds the hierarchical IDs of the registered {@link EObject}s contained in the given resource to
   * the given mapping. Elements of other resources contained in it (cross-resource containment) are
   * skipped with their contents.
   */
  private void addUuidToIdMappingOfResource(
      Resource resource,
      HierarchicalIdCalculator idCalculator,
      Map<Uuid, HierarchicalId> uuidToIdMapping) {
    TreeIterator<EObject> contents = EcoreUtil.getAllContents(resource, false);
    while (contents.hasNext()) {
      EObject eObject = contents.next();
      if (eObject.eResource() != resource) {
        contents.prune();
        continue;
      }
      Uuid uuid = eObjectToUuid.get(eObject);
      if (uuid != null) {
        uuidToIdMapping.put(uuid, idCalculator.getId(eObject));
      }
    }
  }

  /**
   * Apply the given UUID to hierarchical ID mapping to the given {@link UuidResolver} by resolving
   * each ID in the given resolver's resource set and registering the obtained object with the
   * associated UUID. If <code>sourceToTargetResourceMapping</code> is not <code>null</code>, the
   * resources of the obtained and own elements corresponding to a UUID must be a pair in the given
   * mapping.
   *
   * @param uuidToIdMapping is the UUID to hierarchical ID mapping.
   * @param targetUuidResolver is the {@link UuidResolver} to register the given UUIDs in.
   * @param targetResourceSet is the resource set of the given uuid resolver.
   * @param sourceToTargetResourceMapping is the mapping from own resources to the given resolver's
   *     resources, or <code>null</code> if the mapping shall not be validated.
   */
  private void applyUuidToIdMapping(
      Map<Uuid, HierarchicalId> uuidToIdMapping,
      UuidResolver targetUuidResolver,
      ResourceSet targetResourceSet,
      Map<Resource, Resource> sourceToTargetResourceMapping)
      throws IllegalStateException {
    // Looking up a resource in a resource set may compare its URI with that of every resource, so
    // each resource is only looked up once.
    Map<URI, Resource> targetResources = new HashMap<>();
    for (var entry : uuidToIdMapping.entrySet()) {
      Uuid uuid = entry.getKey();
      URI idUri = URI.createURI(entry.getValue().getId());
      // resolves like HierarchicalIdResolver#getEObject, without calculating the object's ID again
      Resource targetResource = targetResources.computeIfAbsent(idUri.trimFragment(),
          resourceUri -> targetResourceSet.getResource(resourceUri, isReadOnlyUri(resourceUri)));
      EObject targetEObject =
          targetResource == null ? null : targetResource.getEObject(idUri.fragment());
      checkState(
          targetEObject != null,
          "could not find object corresponding to %s in resource set %s",
          uuid,
          targetResourceSet);
      if (sourceToTargetResourceMapping != null) {
        EObject sourceEObject = eObjectToUuid.inverse().get(uuid);
        checkState(
            targetEObject.eResource()
                == sourceToTargetResourceMapping.get(sourceEObject.eResource()),
            "resolved object %s to element %s which is contained in wrong resource",
            targetEObject,
            sourceEObject);
      }
      targetUuidResolver.registerEObject(uuid, targetEObject);
    }
  }

  /**
   * The file that {@link #storeAtUri} wrote last, and the paths of the IDs it wrote into it.
   *
   * @param uri the URI of the file
   * @param size the size of the file after writing it
   * @param lastModified the modification time of the file after writing it
   * @param idPaths the paths of the IDs in the file
   */
  private record StoredMapping(URI uri, long size, FileTime lastModified, IdPathSnapshot idPaths) {}
}
