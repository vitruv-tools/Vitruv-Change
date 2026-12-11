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
 * Tests that changing a single-valued attribute is recorded as the expected
 * {@link tools.vitruv.change.atomic.feature.attribute.ReplaceSingleValuedEAttribute}
 * change.
 *
 * <p>Covers setting a value, resetting it to the default, and unsetting it, for
 * both ordinary and unsettable attributes. Unsetting an ordinary attribute is
 * expected to be recorded the same way as setting its default value.
 */
public class ChangeDescription2ReplaceSingleValuedEAttributeTest
        extends ChangeDescription2ChangeTransformationTest {
  /**
   * Write value to non-unsettable EAttribute.
   */
  @Test
  void testReplaceSingleValuedEAttributeValueFromDefault() {
    final Root root = this.getUniquePersistedRoot();
    final List<EChange<EObject>> result =
            this.recordObject(root, it -> it.setSingleValuedEAttribute(42));
    AtomicEChangeAssertHelper.assertEmpty(AtomicEChangeAssertHelper
            .assertReplaceSingleValuedEAttribute(ChangeDescription2ChangeTransformationTest
                            .assertChangeCount(result, 1),
                    root,
                    AllElementTypesPackage.Literals.ROOT__SINGLE_VALUED_EATTRIBUTE,
                    0, 42, false, false));
  }

  /**
   * Write default value to non-unsettable EAttribute.
   */
  @Test
  void testReplaceSingleValuedEAttributeValueWithDefault() {
    final Root root = this.getUniquePersistedRoot();
    root.setSingleValuedEAttribute(42);
    final List<EChange<EObject>> result =
            this.recordObject(root, it -> it.setSingleValuedEAttribute(0));
    AtomicEChangeAssertHelper.assertEmpty(AtomicEChangeAssertHelper
            .assertReplaceSingleValuedEAttribute(ChangeDescription2ChangeTransformationTest
                            .assertChangeCount(result, 1),
                    root,
                    AllElementTypesPackage.Literals.ROOT__SINGLE_VALUED_EATTRIBUTE,
                    42, 0, false, false));
  }

  /**
   * Explicitly unset non-unsettable EAttribute (should be same as writing default value to it).
   */
  @Test
  void testUnsetSingleValuedEAttributeValue() {
    final Root root = this.getUniquePersistedRoot();
    root.setSingleValuedEAttribute(42);
    final List<EChange<EObject>> result = this.recordObject(root,
            it -> it.eUnset(AllElementTypesPackage.Literals.ROOT__SINGLE_VALUED_EATTRIBUTE));
    AtomicEChangeAssertHelper.assertEmpty(AtomicEChangeAssertHelper
            .assertReplaceSingleValuedEAttribute(ChangeDescription2ChangeTransformationTest
                            .assertChangeCount(result, 1),
                    root,
                    AllElementTypesPackage.Literals.ROOT__SINGLE_VALUED_EATTRIBUTE,
                    42, 0, false, false));
  }

  /**
   * Write value to unsettable EAttribute.
   */
  @Test
  void testReplaceUnsettableSingleValuedEAttributeValueFromDefault() {
    final Root root = this.getUniquePersistedRoot();
    final List<EChange<EObject>> result =
            this.recordObject(root, it -> it.setSingleValuedUnsettableEAttribute(42));
    AtomicEChangeAssertHelper.assertEmpty(AtomicEChangeAssertHelper
            .assertReplaceSingleValuedEAttribute(ChangeDescription2ChangeTransformationTest
                            .assertChangeCount(result, 1),
                    root,
                    AllElementTypesPackage.Literals.ROOT__SINGLE_VALUED_UNSETTABLE_EATTRIBUTE,
                    0, 42, false, false));
  }

  /**
   * Write default value to unsettable EAttribute.
   */
  @Test
  void testReplaceUnsettableSingleValuedEAttributeValueWithDefault() {
    final Root root = this.getUniquePersistedRoot();
    root.setSingleValuedUnsettableEAttribute(42);
    final List<EChange<EObject>> result =
            this.recordObject(root, it -> it.setSingleValuedUnsettableEAttribute(0));
    AtomicEChangeAssertHelper.assertEmpty(AtomicEChangeAssertHelper
            .assertReplaceSingleValuedEAttribute(ChangeDescription2ChangeTransformationTest
                            .assertChangeCount(result, 1),
                    root,
                    AllElementTypesPackage.Literals.ROOT__SINGLE_VALUED_UNSETTABLE_EATTRIBUTE,
                    42, 0, false, false));
  }

  /**
   * Unset unsettable EAttribute.
   */
  @Test
  void testUnsetUnsettableSingleValuedEAttributeValue() {
    final Root root = this.getUniquePersistedRoot();
    root.setSingleValuedUnsettableEAttribute(42);
    final List<EChange<EObject>> result = this.recordObject(root, it -> it.eUnset(
            AllElementTypesPackage.Literals.ROOT__SINGLE_VALUED_UNSETTABLE_EATTRIBUTE));
    AtomicEChangeAssertHelper.assertEmpty(AtomicEChangeAssertHelper
            .assertReplaceSingleValuedEAttribute(ChangeDescription2ChangeTransformationTest
                            .assertChangeCount(result, 1),
                    root,
                    AllElementTypesPackage.Literals.ROOT__SINGLE_VALUED_UNSETTABLE_EATTRIBUTE,
                    42, 0, false, true));
  }
}
