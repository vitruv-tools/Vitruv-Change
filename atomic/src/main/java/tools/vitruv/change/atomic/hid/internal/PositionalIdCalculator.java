package tools.vitruv.change.atomic.hid.internal;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import org.eclipse.emf.ecore.EObject;
import org.eclipse.emf.ecore.EReference;
import org.eclipse.emf.ecore.EStructuralFeature;
import org.eclipse.emf.ecore.InternalEObject;
import org.eclipse.emf.ecore.resource.Resource;
import org.eclipse.emf.ecore.util.InternalEList;
import tools.vitruv.change.atomic.hid.ObjectResolutionUtil;

/**
 * Calculates the hierarchic URI fragments that {@link
 * ObjectResolutionUtil#getHierarchicUriFragment} gives, for a model that changes between the calls.
 *
 * <p>Such a fragment contains the index of each element on the path from the resource root in its
 * containing list, which EMF finds by searching the list. Calculating the fragments of many
 * elements of one long list therefore takes quadratic time. This calculator remembers the index it
 * found for each element and uses it again as long as the element is still at that position, which
 * takes constant time to check. A list whose searches have compared {@link
 * #SEARCH_WORK_BEFORE_INDEXING} times as many elements as it has is indexed as a whole. Unlike
 * {@link HierarchicalIdCalculator}, it remembers nothing that a change could make wrong without
 * being noticed: segments that a container calculates itself, as Ecore and UML do with names, are
 * calculated anew every time.
 */
public final class PositionalIdCalculator {
  /**
   * How many times its length elements the searches of a list compare before the whole list is
   * indexed. Remembering the index of an element costs about as much as comparing 50 to 150
   * elements, so indexing a list costs less than the searches before it, also if changes make the
   * remembered indices wrong again and again. Until then, a list is searched like EMF does, so
   * calculating a few fragments in a long list costs no more than before.
   */
  private static final int SEARCH_WORK_BEFORE_INDEXING = 256;

  /** The index each element had in its containing list when it was last searched or indexed. */
  private final Map<Object, Integer> indices = new IdentityHashMap<>();

  /** Elements compared by the searches of each list since it was last indexed as a whole. */
  private final Map<List<?>, SearchWork> searchWork = new IdentityHashMap<>();

  private static final class SearchWork {
    long comparedElements;
  }

  /**
   * Returns the same as {@link ObjectResolutionUtil#getHierarchicUriFragment} for the element in
   * its current position.
   *
   * @param eObject the element, which must be contained in a resource
   * @return the hierarchic URI fragment of the element
   */
  public String getHierarchicUriFragment(EObject eObject) {
    Resource resource = eObject.eResource();
    Deque<String> segments = new ArrayDeque<>();
    EObject current = eObject;
    // an element is in the contents of a resource exactly if that is its direct resource
    while (((InternalEObject) current).eDirectResource() != resource) {
      EObject container = current.eContainer();
      if (container == null) {
        return ObjectResolutionUtil.getHierarchicUriFragment(eObject);
      }
      segments.addFirst(getSegment(container, current));
      current = container;
    }
    int rootIndex = indexOf(resource.getContents(), current);
    if (rootIndex < 0) {
      // ObjectResolutionUtil reports the inconsistent resource
      return ObjectResolutionUtil.getHierarchicUriFragment(eObject);
    }
    StringBuilder fragment = new StringBuilder().append('/').append(rootIndex);
    segments.forEach(segment -> fragment.append('/').append(segment));
    return fragment.toString();
  }

  /** Returns the segment that the container gives to the child. */
  private String getSegment(EObject container, EObject child) {
    EStructuralFeature feature = ((InternalEObject) child).eContainingFeature();
    // a volatile reference, e.g. one backed by a feature map, may give a new list every time
    if (feature instanceof EReference reference
        && reference.isMany()
        && !reference.isVolatile()
        && reference.getEKeys().isEmpty()
        && HierarchicalIdCalculator.usesDefaultSegments(container)) {
      int index = indexOf((List<?>) container.eGet(reference, false), child);
      if (index >= 0) {
        // the segment that BasicEObjectImpl#eURIFragmentSegment builds with List#indexOf
        return "@" + reference.getName() + "." + index;
      }
    }
    return ((InternalEObject) container).eURIFragmentSegment(feature, child);
  }

  /**
   * Returns the index of the element in the list like {@link List#indexOf}, or -1 if it is absent.
   * The list must not contain any element twice, which containment lists and resource contents
   * never do.
   */
  private int indexOf(List<?> list, Object element) {
    int index = rememberedIndex(list, element);
    if (index >= 0) {
      return index;
    }
    int size = list.size();
    if (size > 0 && get(list, size - 1) == element) {
      // the element was probably just added
      indices.put(element, size - 1);
      return size - 1;
    }
    SearchWork work = searchWork.computeIfAbsent(list, l -> new SearchWork());
    if (work.comparedElements >= (long) SEARCH_WORK_BEFORE_INDEXING * size) {
      work.comparedElements = 0;
      for (int i = 0; i < size; i++) {
        indices.put(get(list, i), i);
      }
      return rememberedIndex(list, element);
    }
    index = list instanceof InternalEList<?> internalList
        ? internalList.basicIndexOf(element)
        : list.indexOf(element);
    work.comparedElements += index >= 0 ? index + 1 : size;
    if (index >= 0) {
      indices.put(element, index);
    }
    return index;
  }

  /** Returns the index remembered for the element if it is still its position, -1 otherwise. */
  private int rememberedIndex(List<?> list, Object element) {
    Integer index = indices.get(element);
    return index != null && index < list.size() && get(list, index) == element ? index : -1;
  }

  /** Returns the element at the index without resolving proxies. */
  private static Object get(List<?> list, int index) {
    return list instanceof InternalEList<?> internalList
        ? internalList.basicGet(index)
        : list.get(index);
  }
}
