package tools.vitruv.change.composite;

import allElementTypes.NonRoot;
import allElementTypes.Root;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.vitruv.change.composite.description.TransactionalChange;
import tools.vitruv.change.testutils.metamodels.AllElementTypesCreators;

/**
 * Tests the changed URIs reported by recorded changes.
 */
public class VitruviusChangeURITest extends ChangeDescription2ChangeTransformationTest {
  @Test
  @DisplayName("create model elements and ensure their change URIs match resource URI")
  void createModelElements() {
    final Resource resource = this.resourceAt("test");
    final Root root = AllElementTypesCreators.aet.Root();
    final TransactionalChange<EObject> result =
            this.recordComposite(resource, it -> addRootWithNonRoot(it, root));
    result.getChangedURIs().forEach(uri -> Assertions.assertEquals(resource.getURI(), uri));
  }

  @Test
  @DisplayName("delete resource and ensure change URIs for proxy elements match resource URI")
  void deleteModel() {
    final Resource resource = this.resourceAt("test");
    final Root root = AllElementTypesCreators.aet.Root();
    this.recordComposite(resource, it -> addRootWithNonRoot(it, root));
    final TransactionalChange<EObject> result = this.recordComposite(resource, it -> {
      try {
        it.delete(null);
      } catch (Throwable e) {
        throw new RuntimeException(e);
      }
    });
    resource.getAllContents().forEachRemaining(it -> Assertions.assertTrue(it.eIsProxy()));
    result.getChangedURIs().forEach(uri -> Assertions.assertEquals(resource.getURI(), uri));
  }

  private static void addRootWithNonRoot(final Resource resource, final Root root) {
    final NonRoot nonRoot = AllElementTypesCreators.aet.NonRoot();
    nonRoot.setId("NonRoot");
    root.setId("Root");
    root.setSingleValuedContainmentEReference(nonRoot);
    resource.getContents().add(root);
  }
}
