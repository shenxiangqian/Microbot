package net.runelite.client.plugins.microbot.ui;

import java.awt.BorderLayout;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import javax.swing.JLabel;
import javax.swing.SwingUtilities;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** The compact settings list retains author formatting and reserves enough room for wrapped labels. */
public class MicrobotPluginListRedesignTest
{
    @Test
    public void formattedNamesKeepOneHtmlRootAndExposeAPlainAccessibleName() throws Exception
    {
        SwingUtilities.invokeAndWait(() -> {
            MicrobotPluginListItem item = item("<html>[<font color=#00008B>D</font>] Long Fixture</html>");
            JLabel label = (JLabel) ((BorderLayout) item.getLayout()).getLayoutComponent(BorderLayout.CENTER);

            assertTrue(label.getText().startsWith("<html><div"));
            assertFalse(label.getText().substring("<html>".length()).contains("<html>"));
            assertTrue("the authored tag remains formatted", label.getText().contains("<font color=#00008B>D</font>"));
            assertEquals("Long Fixture", item.getAccessibleContext().getAccessibleName());
        });
    }

    @Test
    public void longNamesWrapWithinTheFixedListWidthAndCanBePainted() throws Exception
    {
        SwingUtilities.invokeAndWait(() -> {
            MicrobotPluginListItem shortItem = item("Short fixture");
            MicrobotPluginListItem longItem = item("A long plugin title with several words that must wrap "
                + "instead of widening the settings list or clipping the following row");
            assertEquals(MicrobotPluginListPanel.LIST_ITEM_WIDTH, longItem.getPreferredSize().width);
            assertTrue(longItem.getPreferredSize().height > shortItem.getPreferredSize().height);

            longItem.setSize(longItem.getPreferredSize());
            longItem.doLayout();
            JLabel label = (JLabel) ((BorderLayout) longItem.getLayout()).getLayoutComponent(BorderLayout.CENTER);
            assertTrue(label.getWidth() > 0);
            assertTrue(label.getHeight() > 0);
            assertTrue(label.getX() + label.getWidth() <= longItem.getWidth());
            BufferedImage image = new BufferedImage(longItem.getWidth(), longItem.getHeight(), BufferedImage.TYPE_INT_ARGB);
            Graphics2D graphics = image.createGraphics();
            try
            {
                longItem.paint(graphics);
            }
            finally
            {
                graphics.dispose();
            }
        });
    }

    private static MicrobotPluginListItem item(String name)
    {
        MicrobotPluginListPanel panel = mock(MicrobotPluginListPanel.class);
        when(panel.getBugReporter()).thenReturn(mock(MicrobotBugReporter.class));
        return new MicrobotPluginListItem(panel,
            new MicrobotPluginConfigurationDescriptor(name, "Settings", new String[0], null, null));
    }
}
