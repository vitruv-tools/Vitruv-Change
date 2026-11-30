package tools.vitruv.change.composite.recording;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import edu.kit.ipd.sdq.commons.util.org.eclipse.emf.ecore.resource.ResourceSetUtil;
import java.util.List;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EEnum;
import org.eclipse.emf.ecore.EEnumLiteral;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.vitruv.change.atomic.feature.FeatureEChange;
import tools.vitruv.change.atomic.hid.HierarchicalId;
import tools.vitruv.change.composite.description.TransactionalChange;
import tools.vitruv.change.composite.description.VitruviusChange;
import tools.vitruv.change.composite.description.VitruviusChangeResolverFactory;

/**
 * An unsettable attribute distinguishes a value that was set explicitly from the default value it
 * returns while it is unset, e.g., a required enum attribute without a default whose first literal
 * is a valid choice. Recording an object created with such an attribute set to its default value
 * must keep it set, as EMF's serialization does.
 */
class ChangeRecorderUnsettableAttributesTest {
  private static final EcoreFactory ECORE = EcoreFactory.eINSTANCE;

  private static final URI RESOURCE_URI = URI.createURI("test://test.holes");

  private final EEnum causeType = ECORE.createEEnum();

  private final EEnumLiteral decision = literal("Decision", 0);

  private final EClass holeClass = ECORE.createEClass();

  private final EAttribute cause = enumAttribute("cause", true);

  private final EAttribute status = enumAttribute("status", false);

  private final ResourceSet resourceSet =
      ResourceSetUtil.withGlobalFactories(new ResourceSetImpl());

  private final ChangeRecorder changeRecorder = new ChangeRecorder(resourceSet);

  ChangeRecorderUnsettableAttributesTest() {
    causeType.setName("Cause");
    causeType.getELiterals().addAll(List.of(decision, literal("Variability", 1)));
    holeClass.setName("Hole");
    holeClass.getEStructuralFeatures().addAll(List.of(cause, status));
    final EPackage holePackage = ECORE.createEPackage();
    holePackage.setName("holes");
    holePackage.setNsURI("http://vitruv.tools/test/unsettableAttributes");
    holePackage.setNsPrefix("holes");
    holePackage.getEClassifiers().addAll(List.of(causeType, holeClass));
  }

  @AfterEach
  void closeRecorder() {
    changeRecorder.close();
  }

  @Test
  @DisplayName("records an unsettable attribute set to its default value on a created object")
  void recordsUnsettableAttributeSetToDefaultValue() {
    final EObject hole = EcoreUtil.create(holeClass);
    hole.eSet(cause, decision);

    final List<EStructuralFeature> recordedFeatures = recordedFeatures(recordInserted(hole));

    assertEquals(1, recordedFeatures.stream().filter(cause::equals).count(), "cause");
  }

  @Test
  @DisplayName("does not record an unsettable attribute that is not set on a created object")
  void doesNotRecordUnsetUnsettableAttribute() {
    final List<EStructuralFeature> recordedFeatures =
        recordedFeatures(recordInserted(EcoreUtil.create(holeClass)));

    assertFalse(recordedFeatures.contains(cause), "cause was recorded");
  }

  @Test
  @DisplayName("does not record an attribute that is not unsettable and holds its default value")
  void doesNotRecordDefaultValueOfAttributeThatIsNotUnsettable() {
    final EObject hole = EcoreUtil.create(holeClass);
    hole.eSet(status, decision);

    final List<EStructuralFeature> recordedFeatures = recordedFeatures(recordInserted(hole));

    assertFalse(recordedFeatures.contains(status), "status was recorded");
  }

  @Test
  @DisplayName("replays an unsettable attribute set to its default value as set")
  void replaysUnsettableAttributeSetToDefaultValue() {
    final EObject hole = EcoreUtil.create(holeClass);
    hole.eSet(cause, decision);
    final VitruviusChange<HierarchicalId> change = VitruviusChangeResolverFactory
        .forHierarchicalIds(resourceSet).assignIds(recordInserted(hole));
    final ResourceSet replayResourceSet =
        ResourceSetUtil.withGlobalFactories(new ResourceSetImpl());
    replayResourceSet.createResource(RESOURCE_URI);

    VitruviusChangeResolverFactory.forHierarchicalIds(replayResourceSet).resolveAndApply(change);

    final EObject replayedHole = replayResourceSet.getResource(RESOURCE_URI, false)
        .getContents().get(0);
    assertTrue(replayedHole.eIsSet(cause), "cause is not set");
    assertEquals(decision, replayedHole.eGet(cause));
  }

  private TransactionalChange<EObject> recordInserted(final EObject hole) {
    final Resource resource = resourceSet.createResource(RESOURCE_URI);
    changeRecorder.addToRecording(resource);
    changeRecorder.beginRecording();
    resource.getContents().add(hole);
    return changeRecorder.endRecording();
  }

  private static List<EStructuralFeature> recordedFeatures(
      final TransactionalChange<EObject> change) {
    return change.getEChanges().stream()
        .filter(FeatureEChange.class::isInstance)
        .map(it -> ((FeatureEChange<?, ?>) it).getAffectedFeature())
        .map(EStructuralFeature.class::cast)
        .toList();
  }

  private static EEnumLiteral literal(final String name, final int value) {
    final EEnumLiteral literal = ECORE.createEEnumLiteral();
    literal.setName(name);
    literal.setValue(value);
    return literal;
  }

  private EAttribute enumAttribute(final String name, final boolean unsettable) {
    final EAttribute attribute = ECORE.createEAttribute();
    attribute.setName(name);
    attribute.setEType(causeType);
    attribute.setUnsettable(unsettable);
    return attribute;
  }
}
