package tools.vitruv.change.composite.recording;

import static org.junit.jupiter.api.Assertions.assertTrue;

import edu.kit.ipd.sdq.commons.util.org.eclipse.emf.ecore.resource.ResourceSetUtil;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EAttribute;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.EcorePackage;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.eclipse.emf.ecore.util.EcoreUtil;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.vitruv.change.composite.description.TransactionalChange;
import tools.vitruv.change.composite.description.VitruviusChangeResolverFactory;

/**
 * An unsettable attribute that was set explicitly to its default value is set, unlike one that only
 * returns that value. Recording a created object must keep it set, as EMF's serialization does.
 */
class ChangeRecorderUnsettableAttributesTest {
  private static final URI RESOURCE_URI = URI.createURI("test://test.counters");

  @Test
  @DisplayName("replays an unsettable attribute set to its default value as set")
  void replaysUnsettableAttributeSetToDefaultValue() {
    final EAttribute count = EcoreFactory.eINSTANCE.createEAttribute();
    count.setName("count");
    count.setEType(EcorePackage.Literals.EINT);
    count.setUnsettable(true);
    final EClass counterClass = EcoreFactory.eINSTANCE.createEClass();
    counterClass.setName("Counter");
    counterClass.getEStructuralFeatures().add(count);
    EcoreFactory.eINSTANCE.createEPackage().getEClassifiers().add(counterClass);
    final EObject counter = EcoreUtil.create(counterClass);
    counter.eSet(count, 0);

    final ResourceSet resourceSet = ResourceSetUtil.withGlobalFactories(new ResourceSetImpl());
    final Resource resource = resourceSet.createResource(RESOURCE_URI);
    final TransactionalChange<EObject> change;
    try (ChangeRecorder changeRecorder = new ChangeRecorder(resourceSet)) {
      changeRecorder.addToRecording(resource);
      changeRecorder.beginRecording();
      resource.getContents().add(counter);
      change = changeRecorder.endRecording();
    }
    final ResourceSet replayResourceSet =
        ResourceSetUtil.withGlobalFactories(new ResourceSetImpl());
    replayResourceSet.createResource(RESOURCE_URI);
    VitruviusChangeResolverFactory.forHierarchicalIds(replayResourceSet).resolveAndApply(
        VitruviusChangeResolverFactory.forHierarchicalIds(resourceSet).assignIds(change));

    final EObject replayedCounter =
        replayResourceSet.getResource(RESOURCE_URI, false).getContents().get(0);
    assertTrue(replayedCounter.eIsSet(count), "count is not set");
  }
}
