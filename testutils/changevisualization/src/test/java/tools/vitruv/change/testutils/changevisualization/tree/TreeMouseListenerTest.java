package tools.vitruv.change.testutils.changevisualization.tree;

import static org.assertj.core.api.Assertions.assertThat;

import java.awt.Component;
import java.awt.Point;
import java.awt.Rectangle;
import java.awt.event.MouseEvent;
import java.util.Arrays;
import javax.swing.JMenuItem;
import javax.swing.JPopupMenu;
import javax.swing.JTree;
import javax.swing.Popup;
import javax.swing.PopupFactory;
import javax.swing.SwingUtilities;
import javax.swing.tree.DefaultMutableTreeNode;
import org.junit.jupiter.api.Test;

class TreeMouseListenerTest {
  @Test
  void emptySpaceWithoutSelectionKeepsMenuAvailable() throws Exception {
    assertContextMenu(-1, -1, -1);
  }

  @Test
  void emptySpacePreservesExistingSelection() throws Exception {
    assertContextMenu(0, -1, 0);
  }

  @Test
  void clickedNodeIsSelectedWhenThereIsNoSelection() throws Exception {
    assertContextMenu(-1, 1, 1);
  }

  @Test
  void clickedNodeReplacesADifferentSelection() throws Exception {
    assertContextMenu(0, 1, 1);
  }

  @Test
  void clickedSelectedNodeRetainsSelection() throws Exception {
    assertContextMenu(1, 1, 1);
  }

  private static void assertContextMenu(int selectedRow, int clickedRow, int expectedRow)
      throws Exception {
    SwingUtilities.invokeAndWait(() -> {
      DefaultMutableTreeNode root = new DefaultMutableTreeNode("root");
      root.add(new DefaultMutableTreeNode("child"));
      JTree tree = new JTree(root) {
        @Override
        public Point getLocationOnScreen() {
          return new Point();
        }
      };
      tree.setSize(300, 300);
      tree.expandRow(0);
      tree.setSelectionRow(selectedRow);

      Point click = new Point(5, tree.getHeight() - 1);
      if (clickedRow >= 0) {
        Rectangle bounds = tree.getRowBounds(clickedRow);
        click = new Point(bounds.x + 1, bounds.y + bounds.height / 2);
      }
      assertThat(tree.getRowForLocation(click.x, click.y)).isEqualTo(clickedRow);

      TabHighlighting highlighting = new TabHighlighting() {
        @Override
        public void setHighlightID(String highlightID) {
          // These tests do not activate highlighting actions.
        }

        @Override
        public String getHighlightID() {
          return null;
        }
      };
      CapturingPopupFactory factory = new CapturingPopupFactory();
      PopupFactory originalFactory = PopupFactory.getSharedInstance();
      try {
        PopupFactory.setSharedInstance(factory);
        MouseEvent event = new MouseEvent(tree, MouseEvent.MOUSE_CLICKED, 0, 0,
            click.x, click.y, 1, false, MouseEvent.BUTTON3);

        new TreeMouseListener(highlighting).mouseClicked(event);

        assertThat(tree.getLeadSelectionRow()).isEqualTo(expectedRow);
        assertThat(factory.menu).isNotNull();
        assertThat(factory.menu.isVisible()).isTrue();
        assertThat(Arrays.stream(factory.menu.getComponents())
            .filter(JMenuItem.class::isInstance)
            .map(JMenuItem.class::cast)
            .map(JMenuItem::getText)
            .toList()).containsExactly(
                "Enter manual highlight ID..",
                "Reset highlight ID",
                "Copy highlight ID to clipboard");
      } finally {
        if (factory.menu != null) {
          factory.menu.setVisible(false);
        }
        PopupFactory.setSharedInstance(originalFactory);
      }
    });
  }

  private static class CapturingPopupFactory extends PopupFactory {
    private JPopupMenu menu;

    @Override
    public Popup getPopup(Component owner, Component contents, int x, int y) {
      menu = (JPopupMenu) contents;
      // Capture the real menu without opening a native window, including in headless CI.
      return new Popup() {
        @Override
        public void show() {
          // The menu is captured instead of displayed.
        }

        @Override
        public void hide() {
          // There is no native popup to dispose.
        }
      };
    }
  }
}
