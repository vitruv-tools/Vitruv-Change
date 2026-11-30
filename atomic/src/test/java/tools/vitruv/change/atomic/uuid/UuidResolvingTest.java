package tools.vitruv.change.atomic.uuid;

import static edu.kit.ipd.sdq.commons.util.org.eclipse.emf.ecore.resource.ResourceSetUtil.withGlobalFactories;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static tools.vitruv.change.testutils.metamodels.AllElementTypesCreators.aet;

import allElementTypes.AllElementTypesPackage;
import allElementTypes.NonRoot;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.atomic.TypeInferringAtomicEChangeFactory;
import tools.vitruv.change.atomic.feature.reference.ReplaceSingleValuedEReference;
import tools.vitruv.change.testutils.RegisterMetamodelsInStandalone;
import tools.vitruv.change.testutils.TestProject;
import tools.vitruv.change.testutils.TestProjectManager;

@ExtendWith({TestProjectManager.class, RegisterMetamodelsInStandalone.class})
class UuidResolvingTest {
  private ResourceSet resourceSet;
  private UuidResolver uuidResolver;
  private Path testProjectPath;

  @BeforeEach
  void setup(@TestProject Path testProjectPath) {
    this.testProjectPath = testProjectPath;
    this.resourceSet = withGlobalFactories(new ResourceSetImpl());
    this.uuidResolver = UuidResolver.create(resourceSet);
  }

  @ParameterizedTest(name = "{0} element(s)")
  @ValueSource(ints = {1, 5, 10, 100})
  @DisplayName("resolve element(s) without resource")
  void registerMultipleElementsWithoutResource(int count) {
    Map<Uuid, EObject> uuidToEObjectMapping =
        IntStream.range(0, count)
            .mapToObj(i -> aet.Root())
            .collect(Collectors.toMap(root -> uuidResolver.generateUuid(root), root -> root));

    uuidToEObjectMapping.forEach((uuid, element) -> uuidResolver.registerEObject(uuid, element));
    uuidToEObjectMapping.forEach(
        (uuid, element) -> {
          assertTrue(uuidResolver.hasUuid(element));
          assertTrue(uuidResolver.hasEObject(uuid));
          assertEquals(element, uuidResolver.getEObject(uuid));
          assertEquals(uuid, uuidResolver.getUuid(element));
        });
  }

  @ParameterizedTest(name = "{0} element(s)")
  @ValueSource(ints = {1, 5, 10, 100})
  @DisplayName("resolve element(s) with resource")
  void registerMultipleElementsWithResource(int count) {
    Map<Uuid, EObject> uuidToEObjectMapping =
        IntStream.range(0, count)
            .mapToObj(
                i -> {
                  var root = aet.Root();
                  URI resourceUri =
                      URI.createFileURI(testProjectPath.resolve("root" + i + ".aet").toString());
                  Resource resource = resourceSet.createResource(resourceUri);
                  resource.getContents().add(root);
                  return root;
                })
            .collect(Collectors.toMap(root -> uuidResolver.generateUuid(root), root -> root));

    uuidToEObjectMapping.forEach((uuid, element) -> uuidResolver.registerEObject(uuid, element));
    uuidToEObjectMapping.forEach(
        (uuid, element) -> {
          assertTrue(uuidResolver.hasUuid(element));
          assertTrue(uuidResolver.hasEObject(uuid));
          assertEquals(element, uuidResolver.getEObject(uuid));
          assertEquals(uuid, uuidResolver.getUuid(element));
        });
  }

  @Test
  @DisplayName("re-register element with same UUID")
  void reregisterElementSame() {
    var root = aet.Root();
    Uuid uuid = uuidResolver.registerEObject(root);

    assertDoesNotThrow(() -> uuidResolver.registerEObject(uuid, root));
  }

  @Test
  @DisplayName("re-register element with changed UUID")
  void reregisterElementChanged() {
      var root = aet.Root();
      Uuid uuid = uuidResolver.registerEObject(root);
      Uuid modifiedUuid = new Uuid(uuid + "modified");

      assertThrows(
          IllegalStateException.class,
          () -> uuidResolver.registerEObject(modifiedUuid, root));
  }

  @Test
  @DisplayName("modify element after registration")
  void modifyElementAfterRegistration() {
    var root = aet.Root();
    Uuid uuid = uuidResolver.registerEObject(root);

    root.setId("newId");
    URI resourceUri = URI.createFileURI(testProjectPath.resolve("root.aet").toString());
    Resource rootResource = resourceSet.createResource(resourceUri);
    rootResource.getContents().add(root);

    assertEquals(root, uuidResolver.getEObject(uuid));
    assertEquals(uuid, uuidResolver.getUuid(root));
  }

  @Test
  @DisplayName("register element in wrong resource set")
  void registerElementInWrongResourceSet() {
      ResourceSet otherResourceSet = withGlobalFactories(new ResourceSetImpl());
      var root = aet.Root();
      URI resourceUri = URI.createFileURI(testProjectPath.resolve("root.aet").toString());
      Resource rootResource = otherResourceSet.createResource(resourceUri);
      rootResource.getContents().add(root);
      Uuid generatedUuid = uuidResolver.generateUuid(root);
      
      assertThrows(IllegalStateException.class, () -> uuidResolver.registerEObject(root));
      assertThrows(IllegalStateException.class, () -> uuidResolver.registerEObject(generatedUuid, root));
      assertFalse(uuidResolver.hasUuid(root));
  }

  @Test
  @DisplayName("generate UUID and resolve it after element deletion")
  void elementDeletionDoesNotRemoveUuid() {
    var root = aet.Root();
    URI resourceUri = URI.createFileURI(testProjectPath.resolve("root.aet").toString());
    Resource rootResource = resourceSet.createResource(resourceUri);
    rootResource.getContents().add(root);
    Uuid uuid = uuidResolver.registerEObject(root);

    EcoreUtil.delete(root);
    assertEquals(root, uuidResolver.getEObject(uuid));
    assertEquals(uuid, uuidResolver.getUuid(root));
    assertTrue(uuidResolver.hasUuid(root));
    assertTrue(uuidResolver.hasEObject(uuid));
  }

  @ParameterizedTest(name = "{0}")
  @ValueSource(strings = {
      "pathmap://TEST_LIBRARY/library.aet", "archive:file:/library.jar!/library.aet"})
  @DisplayName("resolve element in read-only resource without registration")
  void resolveReadOnlyElementWithoutRegistration(String libraryUri) {
    NonRoot libraryElement = createLibraryElement(libraryUri);

    Uuid uuid = uuidResolver.getUuid(libraryElement);
    assertTrue(uuidResolver.hasUuid(libraryElement));
    assertTrue(uuidResolver.hasEObject(uuid));
    assertEquals(libraryElement, uuidResolver.getEObject(uuid));
  }

  @Test
  @DisplayName("assign UUIDs to a change referencing an element in a read-only resource")
  void assignIdsForReferenceToReadOnlyElement() {
    var root = aet.Root();
    URI resourceUri = URI.createFileURI(testProjectPath.resolve("root.aet").toString());
    resourceSet.createResource(resourceUri).getContents().add(root);
    uuidResolver.registerEObject(root);
    NonRoot libraryElement = createLibraryElement("pathmap://TEST_LIBRARY/library.aet");
    root.setSingleValuedNonContainmentEReference(libraryElement);
    EChange<EObject> change = TypeInferringAtomicEChangeFactory.getInstance()
        .<EObject>createReplaceSingleReferenceChange(root,
            AllElementTypesPackage.Literals.ROOT__SINGLE_VALUED_NON_CONTAINMENT_EREFERENCE,
            null, libraryElement);

    var unresolvedChange = (ReplaceSingleValuedEReference<Uuid>)
        new AtomicEChangeUuidResolver(uuidResolver).assignIds(change);
    assertEquals(uuidResolver.getUuid(libraryElement), unresolvedChange.getNewValue());
  }

  private NonRoot createLibraryElement(String libraryUri) {
    NonRoot libraryElement = aet.NonRoot();
    resourceSet.createResource(URI.createURI(libraryUri)).getContents().add(libraryElement);
    return libraryElement;
  }

  static Stream<EClass> classesOfRegisteredPackages() {
    return Stream.of(EcorePackage.Literals.ECLASS, AllElementTypesPackage.Literals.ROOT);
  }

  @ParameterizedTest(name = "{0}")
  @MethodSource("classesOfRegisteredPackages")
  @DisplayName("assign UUIDs to a change referencing an element of a registered package")
  void assignIdsForReferenceToElementOfRegisteredPackage(EClass registeredClass) {
    var unresolvedChange = setTypeAndAssignIds(createManagedReference(), registeredClass);
    assertEquals(registeredClass, uuidResolver.getEObject(unresolvedChange.getNewValue()));
  }

  @Test
  @DisplayName("assign UUIDs to a change referencing an element of a managed resource")
  void assignIdsForReferenceToManagedElement() {
    EReference reference = createManagedReference();
    EClass managedClass = reference.getEContainingClass();
    var unresolvedChange = setTypeAndAssignIds(reference, managedClass);
    assertEquals(uuidResolver.getUuid(managedClass), unresolvedChange.getNewValue());
  }

  @Test
  @DisplayName("resolve reference to element of registered package in another resource set")
  void resolveReferenceToElementOfRegisteredPackageInOtherResourceSet() throws IOException {
    EReference reference = createManagedReference();
    reference.eResource().save(null);
    var unresolvedChange = setTypeAndAssignIds(reference, AllElementTypesPackage.Literals.ROOT);
    URI uuidUri = URI.createFileURI(testProjectPath.resolve("uuid.uuid").toString());
    uuidResolver.storeAtUri(uuidUri);

    ResourceSet otherResourceSet = withGlobalFactories(new ResourceSetImpl());
    otherResourceSet.getResource(reference.eResource().getURI(), true);
    UuidResolver otherUuidResolver = UuidResolver.create(otherResourceSet);
    otherUuidResolver.loadFromUri(uuidUri);
    var resolvedChange = (ReplaceSingleValuedEReference<EObject>)
        new AtomicEChangeUuidResolver(otherUuidResolver).resolveAndApplyForward(unresolvedChange);
    assertEquals(AllElementTypesPackage.Literals.ROOT,
        ((EReference) resolvedChange.getAffectedElement()).getEType());
  }

  /** Creates and registers an Ecore model in a managed resource and returns its reference. */
  private EReference createManagedReference() {
    EPackage ePackage = EcoreFactory.eINSTANCE.createEPackage();
    EClass eClass = EcoreFactory.eINSTANCE.createEClass();
    EReference reference = EcoreFactory.eINSTANCE.createEReference();
    ePackage.getEClassifiers().add(eClass);
    eClass.getEStructuralFeatures().add(reference);
    URI resourceUri = URI.createFileURI(testProjectPath.resolve("model.ecore").toString());
    resourceSet.createResource(resourceUri).getContents().add(ePackage);
    List.of(ePackage, eClass, reference).forEach(uuidResolver::registerEObject);
    return reference;
  }

  private ReplaceSingleValuedEReference<Uuid> setTypeAndAssignIds(
      EReference reference, EClass type) {
    reference.setEType(type);
    EChange<EObject> change = TypeInferringAtomicEChangeFactory.getInstance()
        .<EObject>createReplaceSingleReferenceChange(reference,
            EcorePackage.Literals.ETYPED_ELEMENT__ETYPE, null, type);
    return (ReplaceSingleValuedEReference<Uuid>)
        new AtomicEChangeUuidResolver(uuidResolver).assignIds(change);
  }

  @Test
  @DisplayName("register dangling element")
  void registerDanglingElement() {
    var root = aet.Root();
    uuidResolver.registerEObject(root);
    assertThrows(IllegalStateException.class, () -> uuidResolver.endTransaction());
  }

  @Test
  @DisplayName("clear resource without unregistering elements")
  void clearResourceWithoutUnregistration() {
    var root = aet.Root();
    URI resourceUri = URI.createFileURI(testProjectPath.resolve("root.aet").toString());
    Resource rootResource = resourceSet.createResource(resourceUri);
    rootResource.getContents().add(root);
    Uuid uuid = uuidResolver.registerEObject(root);

    uuidResolver.endTransaction();
    assertEquals(root, uuidResolver.getEObject(uuid));

    rootResource.getContents().clear();
    assertThrows(IllegalStateException.class, () -> uuidResolver.endTransaction());
  }

  @Test
  @DisplayName("unregister element without unregistering its contents")
  void unregisterContainerWithoutUnregisteringContents() {
    var root = aet.Root();
    NonRoot child = aet.NonRoot();
    root.setSingleValuedContainmentEReference(child);
    URI resourceUri = URI.createFileURI(testProjectPath.resolve("root.aet").toString());
    resourceSet.createResource(resourceUri).getContents().add(root);
    final Uuid rootUuid = uuidResolver.registerEObject(root);
    uuidResolver.registerEObject(child);
    uuidResolver.endTransaction();

    EcoreUtil.remove(root);
    uuidResolver.unregisterEObject(rootUuid, root);

    // The child is not touched in this transaction, but left the resource set with its container.
    assertThrows(IllegalStateException.class, () -> uuidResolver.endTransaction());
  }

  @Test
  @DisplayName("unregister element together with its contents")
  void unregisterContainerAndContents() {
    var root = aet.Root();
    NonRoot child = aet.NonRoot();
    root.setSingleValuedContainmentEReference(child);
    URI resourceUri = URI.createFileURI(testProjectPath.resolve("root.aet").toString());
    resourceSet.createResource(resourceUri).getContents().add(root);
    final Uuid rootUuid = uuidResolver.registerEObject(root);
    final Uuid childUuid = uuidResolver.registerEObject(child);
    uuidResolver.endTransaction();

    EcoreUtil.remove(root);
    uuidResolver.unregisterEObject(childUuid, child);
    uuidResolver.unregisterEObject(rootUuid, root);

    assertDoesNotThrow(() -> uuidResolver.endTransaction());
  }
}
