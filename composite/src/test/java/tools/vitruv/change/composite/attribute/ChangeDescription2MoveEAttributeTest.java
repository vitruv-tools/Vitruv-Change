package tools.vitruv.change.composite.attribute;

import allElementTypes.AllElementTypesPackage;
import allElementTypes.Root;
import java.util.List;
import org.eclipse.emf.ecore.EObject;
import org.junit.jupiter.api.Test;
import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.composite.ChangeDescription2ChangeTransformationTest;
import tools.vitruv.change.composite.util.AtomicEChangeAssertHelper;

/**
 * Tests the recording of value moves within multi-valued attributes.
 */
public class ChangeDescription2MoveEAttributeTest
        extends ChangeDescription2ChangeTransformationTest {
  @Test
  void moveMultiValuedEAttribute() {
    final Root root = this.getUniquePersistedRoot();
    root.getMultiValuedEAttribute().addAll(List.of(42, 55, 66));
    final List<EChange<EObject>> result =
            this.recordObject(root, it -> it.getMultiValuedEAttribute().move(0, 1));
    AtomicEChangeAssertHelper.assertEmpty(AtomicEChangeAssertHelper
            .assertInsertEAttribute(AtomicEChangeAssertHelper
                            .assertRemoveEAttribute(ChangeDescription2ChangeTransformationTest
                                            .assertChangeCount(result, 2),
                                    root,
                                    AllElementTypesPackage.Literals.ROOT__MULTI_VALUED_EATTRIBUTE,
                                    55, 1),
                    AllElementTypesPackage.Literals.ROOT__MULTI_VALUED_EATTRIBUTE,
                    55, 0, false));
  }

  @Test
  void moveMultiValuedUnsettableEAttribute() {
    final Root root = this.getUniquePersistedRoot();
    root.getMultiValuedUnsettableEAttribute().addAll(List.of(42, 55, 66));
    final List<EChange<EObject>> result =
            this.recordObject(root, it -> it.getMultiValuedUnsettableEAttribute().move(0, 1));
    AtomicEChangeAssertHelper.assertEmpty(AtomicEChangeAssertHelper
            .assertInsertEAttribute(AtomicEChangeAssertHelper
                            .assertRemoveEAttribute(ChangeDescription2ChangeTransformationTest
                                            .assertChangeCount(result, 2),
                                    root,
                                    AllElementTypesPackage.Literals
                                            .ROOT__MULTI_VALUED_UNSETTABLE_EATTRIBUTE,
                                    55, 1),
                    AllElementTypesPackage.Literals.ROOT__MULTI_VALUED_UNSETTABLE_EATTRIBUTE,
                    55, 0, false));
  }

  @Test
  void moveMultiValuedUnorderedEAttribute() {
    final Root root = this.getUniquePersistedRoot();
    root.getMultiValuedUnorderedEAttribute().addAll(List.of(42, 55, 66));
    final List<EChange<EObject>> result =
            this.recordObject(root, it -> it.getMultiValuedUnorderedEAttribute().move(0, 1));
    AtomicEChangeAssertHelper.assertEmpty(AtomicEChangeAssertHelper
            .assertInsertEAttribute(AtomicEChangeAssertHelper
                            .assertRemoveEAttribute(ChangeDescription2ChangeTransformationTest
                                            .assertChangeCount(result, 2),
                                    root,
                                    AllElementTypesPackage.Literals
                                            .ROOT__MULTI_VALUED_UNORDERED_EATTRIBUTE,
                                    55, 1),
                    AllElementTypesPackage.Literals
                            .ROOT__MULTI_VALUED_UNORDERED_EATTRIBUTE,
                    55, 0, false));
  }
}
