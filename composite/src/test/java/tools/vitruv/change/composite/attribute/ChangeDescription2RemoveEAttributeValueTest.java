package tools.vitruv.change.composite.attribute;

import allElementTypes.AllElementTypesPackage;
import allElementTypes.Root;
import java.util.List;
import org.eclipse.emf.ecore.EObject;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import tools.vitruv.change.atomic.EChange;
import tools.vitruv.change.composite.ChangeDescription2ChangeTransformationTest;
import tools.vitruv.change.composite.util.AtomicEChangeAssertHelper;

/**
 * Tests that removing values from a multi-valued attribute is recorded as the
 * expected {@link tools.vitruv.change.atomic.feature.attribute.RemoveEAttributeValue}
 * changes.
 *
 * <p>Covers removing single values, clearing the attribute, and removing values
 * from an unsettable attribute, both with and without an explicit unset.
 */
public class ChangeDescription2RemoveEAttributeValueTest
        extends ChangeDescription2ChangeTransformationTest {
  /**
   * Remove attribute value from multi-valued EAttribute.
   */
  @Test
  void testRemoveEAttributeValue() {
    final Root root = this.getUniquePersistedRoot();
    root.getMultiValuedEAttribute().addAll(List.of(42, 55, 66));
    final List<EChange<EObject>> result = this.recordObject(root, it -> {
      it.getMultiValuedEAttribute().remove(2);
      it.getMultiValuedEAttribute().remove(0);
      it.getMultiValuedEAttribute().remove(0);
    });
    AtomicEChangeAssertHelper.assertEmpty(AtomicEChangeAssertHelper
            .assertRemoveEAttribute(AtomicEChangeAssertHelper
                            .assertRemoveEAttribute(AtomicEChangeAssertHelper
                                            .assertRemoveEAttribute(
                                                    ChangeDescription2ChangeTransformationTest
                                                            .assertChangeCount(result, 3), root,
                                                    AllElementTypesPackage.Literals
                                                            .ROOT__MULTI_VALUED_EATTRIBUTE,
                                                    66, 2), root,
                                    AllElementTypesPackage.Literals
                                            .ROOT__MULTI_VALUED_EATTRIBUTE,
                                    42, 0),
                    root,
                    AllElementTypesPackage.Literals.ROOT__MULTI_VALUED_EATTRIBUTE,
                    55, 0));
  }

  /**
   * Clear several attributes in a multi-valued EAttribute.
   */
  @Test
  void testClearEAttributeValue() {
    final Root root = this.getUniquePersistedRoot();
    root.getMultiValuedEAttribute().addAll(List.of(42, 55));
    final List<EChange<EObject>> result =
            this.recordObject(root, it -> it.getMultiValuedEAttribute().clear());
    AtomicEChangeAssertHelper.assertEmpty(AtomicEChangeAssertHelper
            .assertRemoveEAttribute(AtomicEChangeAssertHelper
                            .assertRemoveEAttribute(ChangeDescription2ChangeTransformationTest
                                            .assertChangeCount(result, 2),
                                    root,
                                    AllElementTypesPackage.Literals.ROOT__MULTI_VALUED_EATTRIBUTE,
                                    55, 1),
                    root,
                    AllElementTypesPackage.Literals.ROOT__MULTI_VALUED_EATTRIBUTE,
                    42, 0));
  }

  /**
   * Remove attribute value from unsettable multi-valued EAttribute (should not be an unset).
   */
  @Test
  void testRemoveUnsettableEAttributeValue() {
    final Root root = this.getUniquePersistedRoot();
    Assertions.assertFalse(
            root.eIsSet(AllElementTypesPackage.Literals.ROOT__MULTI_VALUED_UNSETTABLE_EATTRIBUTE));
    root.getMultiValuedUnsettableEAttribute().add(42);
    Assertions.assertTrue(
            root.eIsSet(AllElementTypesPackage.Literals.ROOT__MULTI_VALUED_UNSETTABLE_EATTRIBUTE));
    final List<EChange<EObject>> result =
            this.recordObject(root, it -> it.getMultiValuedUnsettableEAttribute().removeFirst());
    Assertions.assertTrue(
            root.eIsSet(AllElementTypesPackage.Literals.ROOT__MULTI_VALUED_UNSETTABLE_EATTRIBUTE));
    AtomicEChangeAssertHelper.assertEmpty(AtomicEChangeAssertHelper
            .assertRemoveEAttribute(ChangeDescription2ChangeTransformationTest
                            .assertChangeCount(result, 1),
                    root,
                    AllElementTypesPackage.Literals.ROOT__MULTI_VALUED_UNSETTABLE_EATTRIBUTE,
                    42, 0));
  }

  @Test
  void testUnsetEAttributeValue() {
    final Root root = this.getUniquePersistedRoot();
    root.getMultiValuedUnsettableEAttribute().add(42);
    final List<EChange<EObject>> result = this.recordObject(root, it -> it.eUnset(
            AllElementTypesPackage.Literals.ROOT__MULTI_VALUED_UNSETTABLE_EATTRIBUTE));
    AtomicEChangeAssertHelper.assertEmpty(AtomicEChangeAssertHelper
            .assertUnsetFeature(AtomicEChangeAssertHelper
                            .assertRemoveEAttribute(ChangeDescription2ChangeTransformationTest
                                            .assertChangeCount(result, 2),
                                    root,
                                    AllElementTypesPackage.Literals
                                            .ROOT__MULTI_VALUED_UNSETTABLE_EATTRIBUTE,
                                    42, 0),
                    root,
                    AllElementTypesPackage.Literals.ROOT__MULTI_VALUED_UNSETTABLE_EATTRIBUTE));
  }

  @Test
  void testUnsetEAttributeValuesWithSeveralValues() {
    final Root root = this.getUniquePersistedRoot();
    Assertions.assertFalse(root.isSetMultiValuedUnsettableEAttribute());
    root.getMultiValuedUnsettableEAttribute().addAll(List.of(42, 22));
    Assertions.assertTrue(root.isSetMultiValuedUnsettableEAttribute());
    final List<EChange<EObject>> result = this.recordObject(root, it -> it.eUnset(
            AllElementTypesPackage.Literals.ROOT__MULTI_VALUED_UNSETTABLE_EATTRIBUTE));
    Assertions.assertFalse(root.isSetMultiValuedUnsettableEAttribute());
    AtomicEChangeAssertHelper.assertEmpty(AtomicEChangeAssertHelper
            .assertUnsetFeature(
                    AtomicEChangeAssertHelper.assertRemoveEAttribute(AtomicEChangeAssertHelper
                                    .assertRemoveEAttribute(
                                            ChangeDescription2ChangeTransformationTest
                                                    .assertChangeCount(result, 3), root,
                                            AllElementTypesPackage
                                                    .Literals
                                                    .ROOT__MULTI_VALUED_UNSETTABLE_EATTRIBUTE,
                                            22, 1), root,
                            AllElementTypesPackage.Literals
                                    .ROOT__MULTI_VALUED_UNSETTABLE_EATTRIBUTE,
                            42, 0), root,
                    AllElementTypesPackage.Literals.ROOT__MULTI_VALUED_UNSETTABLE_EATTRIBUTE));
  }
}
