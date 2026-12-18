package tools.vitruv.change.atomic.resolve;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import org.eclipse.emf.common.util.URI;
import org.eclipse.emf.ecore.EClass;
import org.eclipse.emf.ecore.EPackage;
import org.eclipse.emf.ecore.EcoreFactory;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.resource.ResourceSet;
import org.eclipse.emf.ecore.resource.impl.ResourceImpl;
import org.eclipse.emf.ecore.resource.impl.ResourceSetImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Tests for {@link ElementRemovalTracker}. */
class ElementRemovalTrackerTest {
  private ResourceSet resourceSet;
  private Resource resource;
  private EPackage root;
  private EClass child;
  private EClass otherChild;
  private ElementRemovalTracker tracker;

  @BeforeEach
  void setup() {
    resourceSet = new ResourceSetImpl();
    resource = new ResourceImpl(URI.createURI("test:/model.ecore"));
    resourceSet.getResources().add(resource);
    root = EcoreFactory.eINSTANCE.createEPackage();
    child = EcoreFactory.eINSTANCE.createEClass();
    otherChild = EcoreFactory.eINSTANCE.createEClass();
    root.getEClassifiers().add(child);
    root.getEClassifiers().add(otherChild);
    resource.getContents().add(root);
    tracker = new ElementRemovalTracker(resourceSet);
    tracker.endTransaction();
  }

  @Test
  void returnsTouchedElements_butNoUntouchedOnesThatAreStillInTheResourceSet() {
    tracker.touch(child);

    assertEquals(Set.of(child), tracker.getElementsThatMayHaveLeft());
  }

  @Test
  void returnsTheContentsOfATouchedElementThatLeftTheResourceSet() {
    resource.getContents().remove(root);
    tracker.touch(root);

    assertEquals(Set.of(root, child, otherChild), tracker.getElementsThatMayHaveLeft());
  }

  @Test
  void returnsRootsRemovedFromTheirResource_andTheirContents_withoutBeingTouched() {
    resource.getContents().clear();

    assertEquals(Set.of(root, child, otherChild), tracker.getElementsThatMayHaveLeft());
  }

  @Test
  void returnsTheRootsOfAResourceRemovedFromTheResourceSet() {
    resourceSet.getResources().remove(resource);

    assertEquals(Set.of(root, child, otherChild), tracker.getElementsThatMayHaveLeft());
  }

  @Test
  void returnsARootThatMovedToAnotherResource_withoutItsContents() {
    Resource otherResource = new ResourceImpl(URI.createURI("test:/other.ecore"));
    resourceSet.getResources().add(otherResource);
    otherResource.getContents().add(root);

    assertEquals(Set.of(root), tracker.getElementsThatMayHaveLeft());
  }

  @Test
  void endingATransaction_forgetsTouchedElements_andRemembersTheCurrentRoots() {
    tracker.touch(child);
    tracker.endTransaction();
    assertTrue(tracker.getElementsThatMayHaveLeft().isEmpty());

    EPackage newRoot = EcoreFactory.eINSTANCE.createEPackage();
    resource.getContents().add(newRoot);
    tracker.endTransaction();
    resource.getContents().remove(newRoot);

    assertEquals(Set.of(newRoot), tracker.getElementsThatMayHaveLeft());
  }

  @Test
  void leavesElementsTouchedByAnotherOpenTransaction_andTheirContents_toThatTransaction()
      throws InterruptedException {
    resource.getContents().remove(root);
    tracker.touch(root);
    touchOnOtherThread(root, otherChild);

    // root and otherChild are being removed by the other thread; child is only reached via root
    assertTrue(tracker.getElementsThatMayHaveLeft().isEmpty());
  }

  @Test
  void skipsContentsTouchedByAnotherOpenTransaction() throws InterruptedException {
    resource.getContents().remove(root);
    tracker.touch(root);
    touchOnOtherThread(child);

    assertEquals(Set.of(root, otherChild), tracker.getElementsThatMayHaveLeft());
  }

  @Test
  void checksElementsAgain_whenTheOtherTransactionHasEnded() throws InterruptedException {
    resource.getContents().remove(root);
    tracker.touch(root);
    Thread other = new Thread(() -> {
      tracker.touch(root);
      tracker.endTransaction();
    });
    other.start();
    other.join();

    assertEquals(Set.of(root, child, otherChild), tracker.getElementsThatMayHaveLeft());
  }

  private void touchOnOtherThread(org.eclipse.emf.ecore.EObject... elements)
      throws InterruptedException {
    java.util.concurrent.CountDownLatch touched = new java.util.concurrent.CountDownLatch(1);
    java.util.concurrent.CountDownLatch release = new java.util.concurrent.CountDownLatch(1);
    Thread other = new Thread(() -> {
      for (var element : elements) {
        tracker.touch(element);
      }
      touched.countDown();
      try {
        release.await();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
    });
    other.setDaemon(true);
    other.start();
    touched.await();
  }
}
