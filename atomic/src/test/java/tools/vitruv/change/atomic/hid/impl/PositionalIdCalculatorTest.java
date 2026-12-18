package tools.vitruv.change.atomic.hid.impl;

import static edu.kit.ipd.sdq.commons.util.org.eclipse.emf.ecore.resource.ResourceSetUtil.withGlobalFactories;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static tools.vitruv.change.testutils.metamodels.AllElementTypesCreators.aet;

import allElementTypes.NonRoot;
import allElementTypes.NonRootObjectContainerHelper;
import allElementTypes.Root;
import allElementTypes.ValueBased;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.Supplier;
import org.eclipse.emf.common.util.EList;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAnnotation;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EClassifier;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.impl.DynamicEObjectImpl;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceImpl;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.vitruv.change.atomic.hid.ObjectResolutionUtil;
import tools.vitruv.change.atomic.hid.internal.PositionalIdCalculator;
import tools.vitruv.change.testutils.RegisterMetamodelsInStandalone;
import tools.vitruv.change.testutils.TestProject;
import tools.vitruv.change.testutils.TestProjectManager;

@ExtendWith({TestProjectManager.class, RegisterMetamodelsInStandalone.class})
class PositionalIdCalculatorTest {
  private static final int RANDOM_CHANGES = 300;

  private ResourceSet resourceSet;
  private Path testProjectPath;
  private Random random;

  @BeforeEach
  void setup(@TestProject Path testProjectPath) {
    this.testProjectPath = testProjectPath;
    this.resourceSet = withGlobalFactories(new ResourceSetImpl());
    this.random = new Random(0);
  }

  @Test
  @DisplayName("calculate the fragments of the elements of a long list while it changes")
  void calculateFragmentsInChangingLongList() {
    Root root = aet.Root();
    EList<NonRoot> children = root.getMultiValuedContainmentEReference();
    addNonRoots(children, 1000);
    createResource("root.aet").getContents().add(root);
    PositionalIdCalculator calculator = new PositionalIdCalculator();

    assertFragmentsOfChildren(calculator, children);
    children.add(0, aet.NonRoot());
    assertFragmentsOfChildren(calculator, children);
    children.remove(500);
    children.move(10, 900);
    addNonRoots(children, 100);
    assertFragmentsOfChildren(calculator, children);
  }

  @ParameterizedTest(name = "seed {0}")
  @ValueSource(longs = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10})
  @DisplayName("calculate the same fragments as ObjectResolutionUtil while the model changes")
  void sameFragmentsWhileModelChanges(long seed) {
    random = new Random(seed);
    List<Resource> resources = List.of(createResource("model.aet"), createResource("other.aet"));
    resources.get(0).getContents().add(createRoot(2));
    resources.get(0).getContents().add(createValueBased(3));
    resources.get(0).getContents().add(createRoot(2));
    PositionalIdCalculator calculator = new PositionalIdCalculator();

    for (int step = 0; step < RANDOM_CHANGES; step++) {
      String change = changeRandomly(resources);
      int currentStep = step;
      assertSameFragments(calculator, elementsToCheck(resources),
          () -> "seed " + seed + ", step " + currentStep + " after " + change);
    }
  }

  @Test
  @DisplayName("calculate the same fragments as ObjectResolutionUtil for a root that is contained"
      + " in another root")
  void sameFragmentsForContainedRoot() {
    Root first = aet.Root();
    addNonRoots(first.getMultiValuedContainmentEReference(), 3);
    Root second = aet.Root();
    addNonRoots(second.getMultiValuedContainmentEReference(), 3);
    first.setRecursiveRoot(second);
    Resource resource = createResource("roots.aet");
    resource.getContents().add(first);
    // with a containment reference that resolves proxies, the root stays in its container
    resource.getContents().add(second);
    assertEquals(first, second.eContainer());

    assertSameFragments(new PositionalIdCalculator(), allContents(resource), () -> "");
  }

  @Test
  @DisplayName("calculate the same fragments as ObjectResolutionUtil for containers that build"
      + " their own segments")
  void sameFragmentsForOwnSegments() {
    // Ecore elements use the names of their contents in fragment segments, not their indices
    EPackage ePackage = EcoreFactory.eINSTANCE.createEPackage();
    ePackage.setName("package");
    for (int i = 0; i < 50; i++) {
      EClass eClass = EcoreFactory.eINSTANCE.createEClass();
      eClass.setName("Class" + i % 7);
      EAnnotation annotation = EcoreFactory.eINSTANCE.createEAnnotation();
      annotation.setSource("source" + i % 3);
      annotation.getContents().add(createRoot(0));
      eClass.getEAnnotations().add(annotation);
      ePackage.getEClassifiers().add(eClass);
    }
    Resource resource = createResource("package.ecore");
    resource.getContents().add(ePackage);
    PositionalIdCalculator calculator = new PositionalIdCalculator();

    EList<EClassifier> classifiers = ePackage.getEClassifiers();
    for (int step = 0; step < 50; step++) {
      classifiers.move(random.nextInt(classifiers.size()), random.nextInt(classifiers.size()));
      EClass eClass = (EClass) classifiers.get(random.nextInt(classifiers.size()));
      eClass.setName("Class" + random.nextInt(7));
      Root root = (Root) eClass.getEAnnotations().get(0).getContents().get(0);
      EList<NonRoot> children = root.getMultiValuedContainmentEReference();
      children.add(random.nextInt(children.size() + 1), aet.NonRoot());
      int currentStep = step;
      assertSameFragments(calculator, allContents(resource), () -> "step " + currentStep);
    }
  }

  @Test
  @DisplayName("calculate the same fragments as ObjectResolutionUtil for references with keys")
  void sameFragmentsForReferencesWithKeys() {
    EcoreFactory ecore = EcoreFactory.eINSTANCE;
    EClass node = ecore.createEClass();
    node.setName("Node");
    EAttribute name = ecore.createEAttribute();
    name.setName("name");
    name.setEType(EcorePackage.Literals.ESTRING);
    EReference keyed = createContainmentList("keyed", node);
    keyed.getEKeys().add(name);
    EReference children = createContainmentList("children", node);
    node.getEStructuralFeatures().addAll(List.of(name, keyed, children));
    EPackage ePackage = ecore.createEPackage();
    ePackage.setName("dynamic");
    ePackage.getEClassifiers().add(node);

    EObject root = new DynamicEObjectImpl(node);
    for (int i = 0; i < 60; i++) {
      EObject child = new DynamicEObjectImpl(node);
      for (int j = 0; j < 4; j++) {
        EObject keyedChild = new DynamicEObjectImpl(node);
        keyedChild.eSet(name, "key" + (i + j) % 5);
        getList(child, keyed).add(keyedChild);
      }
      getList(root, children).add(child);
    }
    Resource resource = new ResourceImpl(URI.createURI("dynamic"));
    resourceSet.getResources().add(resource);
    resource.getContents().add(root);
    PositionalIdCalculator calculator = new PositionalIdCalculator();

    EList<EObject> rootChildren = getList(root, children);
    for (int step = 0; step < 50; step++) {
      rootChildren.move(random.nextInt(rootChildren.size()), random.nextInt(rootChildren.size()));
      EList<EObject> keyedChildren =
          getList(rootChildren.get(random.nextInt(rootChildren.size())), keyed);
      keyedChildren.move(random.nextInt(keyedChildren.size()), 0);
      int currentStep = step;
      assertSameFragments(calculator, allContents(resource), () -> "step " + currentStep);
    }
  }

  private static void assertFragmentsOfChildren(
      PositionalIdCalculator calculator, List<NonRoot> children) {
    for (int i = children.size() - 1; i >= 0; i--) {
      assertEquals(
          "/0/@multiValuedContainmentEReference." + i,
          calculator.getHierarchicUriFragment(children.get(i)));
    }
  }

  private static void assertSameFragments(
      PositionalIdCalculator calculator, List<EObject> elements, Supplier<String> context) {
    for (EObject element : elements) {
      assertEquals(
          ObjectResolutionUtil.getHierarchicUriFragment(element),
          calculator.getHierarchicUriFragment(element),
          () -> context.get() + ": " + element);
    }
  }

  /** A list of contained elements: the contents of a container's reference or of a resource. */
  private record ContainmentList(EObject container, EReference reference, EList<EObject> elements) {
    boolean accepts(EObject element) {
      return reference == null || reference.getEReferenceType().isInstance(element);
    }

    @Override
    public String toString() {
      return reference == null ? "resource contents" : reference.getName() + " of " + container;
    }
  }

  /**
   * Changes the model in the resources in one of the ways that changes the positions of elements.
   */
  private String changeRandomly(List<Resource> resources) {
    List<ContainmentList> lists = containmentLists(resources);
    ContainmentList target = lists.get(random.nextInt(lists.size()));
    EList<EObject> elements = target.elements();
    int size = elements.size();
    switch (random.nextInt(9)) {
      case 0 -> {
        elements.add(random.nextInt(size + 1), newElement(target));
        return "insertion into " + target;
      }
      case 1 -> {
        int count = 1 + random.nextInt(30);
        for (int i = 0; i < count; i++) {
          elements.add(newElement(target));
        }
        return "appending " + count + " elements to " + target;
      }
      case 2 -> {
        int count = 1 + random.nextInt(5);
        for (int i = 0; i < count; i++) {
          elements.add(0, newElement(target));
        }
        return "inserting " + count + " elements at the front of " + target;
      }
      case 3 -> {
        if (size > 0) {
          elements.remove(random.nextInt(size));
          return "removal from " + target;
        }
      }
      case 4 -> {
        if (size > 1) {
          elements.move(random.nextInt(size), random.nextInt(size));
          return "move within " + target;
        }
      }
      case 5 -> {
        if (size > 1) {
          EObject element = elements.remove(random.nextInt(size));
          elements.add(random.nextInt(size), element);
          return "removal and reinsertion into " + target;
        }
      }
      case 6 -> {
        return moveToOtherList(lists);
      }
      case 7 -> {
        // with containment references that resolve proxies, the element stays in its container
        Resource resource = resources.get(random.nextInt(resources.size()));
        List<EObject> contained = lists.stream()
            .filter(list -> list.reference() != null)
            .flatMap(list -> list.elements().stream())
            .filter(element -> !resource.getContents().contains(element))
            .toList();
        if (!contained.isEmpty()) {
          EObject element = contained.get(random.nextInt(contained.size()));
          resource.getContents().add(random.nextInt(resource.getContents().size() + 1), element);
          return "adding " + element + " to the contents of " + resource.getURI().lastSegment();
        }
      }
      default -> {
        List<Root> roots = resources.stream()
            .flatMap(resource -> allContents(resource).stream())
            .filter(Root.class::isInstance)
            .map(Root.class::cast)
            .toList();
        if (!roots.isEmpty()) {
          Root root = roots.get(random.nextInt(roots.size()));
          root.setRecursiveRoot(random.nextBoolean() ? createRoot(1) : null);
          root.setSingleValuedContainmentEReference(aet.NonRoot());
          return "replacing single-valued contents of " + root;
        }
      }
    }
    return "no change";
  }

  /** Moves an element into another list, which removes it from its container. */
  private String moveToOtherList(List<ContainmentList> lists) {
    List<EObject> elements = lists.stream().flatMap(list -> list.elements().stream()).toList();
    if (elements.isEmpty()) {
      return "no change";
    }
    EObject element = elements.get(random.nextInt(elements.size()));
    List<ContainmentList> targets = lists.stream()
        .filter(list -> list.accepts(element) && !list.elements().contains(element))
        .filter(list -> list.container() == null
            || !EcoreUtil.isAncestor(element, list.container()))
        .toList();
    if (targets.isEmpty()) {
      return "no change";
    }
    ContainmentList target = targets.get(random.nextInt(targets.size()));
    target.elements().add(random.nextInt(target.elements().size() + 1), element);
    return "moving " + element + " into " + target;
  }

  private List<EObject> elementsToCheck(List<Resource> resources) {
    List<EObject> elements = new ArrayList<>();
    switch (random.nextInt(4)) {
      case 0 -> resources.forEach(resource -> elements.addAll(allContents(resource)));
      case 1, 2 -> {
        List<ContainmentList> lists = containmentLists(resources);
        elements.addAll(lists.get(random.nextInt(lists.size())).elements());
        if (random.nextBoolean()) {
          Collections.reverse(elements);
        }
      }
      default -> {
        List<EObject> all = new ArrayList<>();
        resources.forEach(resource -> all.addAll(allContents(resource)));
        for (int i = 0; i < 10 && !all.isEmpty(); i++) {
          elements.add(all.get(random.nextInt(all.size())));
        }
      }
    }
    return elements;
  }

  private static List<ContainmentList> containmentLists(List<Resource> resources) {
    Set<EList<EObject>> seen = Collections.newSetFromMap(new IdentityHashMap<>());
    List<ContainmentList> lists = new ArrayList<>();
    for (Resource resource : resources) {
      lists.add(new ContainmentList(null, null, resource.getContents()));
      for (EObject element : allContents(resource)) {
        for (EReference reference : element.eClass().getEAllContainments()) {
          if (reference.isMany()) {
            EList<EObject> list = getList(element, reference);
            if (seen.add(list)) {
              lists.add(new ContainmentList(element, reference, list));
            }
          }
        }
      }
    }
    return lists;
  }

  private EObject newElement(ContainmentList target) {
    List<EObject> candidates = new ArrayList<>(List.of(aet.NonRoot()));
    if (random.nextBoolean()) {
      candidates.add(createValueBased(2));
      candidates.add(createRoot(1));
    }
    List<EObject> accepted = candidates.stream().filter(target::accepts).toList();
    return accepted.get(random.nextInt(accepted.size()));
  }

  private Root createRoot(int depth) {
    Root root = aet.Root();
    addNonRoots(root.getMultiValuedContainmentEReference(), random.nextInt(60));
    addNonRoots(root.getMultiValuedUnorderedContainmentEReference(), random.nextInt(10));
    NonRootObjectContainerHelper helper = aet.NonRootObjectContainerHelper();
    addNonRoots(helper.getNonRootObjectsContainment(), random.nextInt(20));
    root.setNonRootObjectContainerHelper(helper);
    if (depth > 0) {
      root.setRecursiveRoot(createRoot(depth - 1));
    }
    return root;
  }

  private ValueBased createValueBased(int depth) {
    ValueBased valueBased = aet.ValueBased();
    int childrenCount = random.nextInt(6);
    for (int i = 0; i < childrenCount; i++) {
      valueBased.getChildren().add(
          depth > 0 && random.nextBoolean() ? createValueBased(depth - 1) : aet.NonRoot());
    }
    return valueBased;
  }

  private static void addNonRoots(List<NonRoot> list, int count) {
    for (int i = 0; i < count; i++) {
      list.add(aet.NonRoot());
    }
  }

  private static EReference createContainmentList(String name, EClass type) {
    EReference reference = EcoreFactory.eINSTANCE.createEReference();
    reference.setName(name);
    reference.setEType(type);
    reference.setContainment(true);
    reference.setUpperBound(-1);
    return reference;
  }

  @SuppressWarnings("unchecked")
  private static EList<EObject> getList(EObject container, EReference reference) {
    return (EList<EObject>) container.eGet(reference);
  }

  private static List<EObject> allContents(Resource resource) {
    List<EObject> contents = new ArrayList<>();
    resource.getAllContents().forEachRemaining(contents::add);
    return contents;
  }

  private Resource createResource(String fileName) {
    return resourceSet.createResource(
        URI.createFileURI(testProjectPath.resolve(fileName).toString()));
  }
}
