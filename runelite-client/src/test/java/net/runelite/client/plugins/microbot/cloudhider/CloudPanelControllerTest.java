package net.runelite.client.plugins.microbot.cloudhider;

import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.SwingUtilities;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

public class CloudPanelControllerTest
{
	@Test
	public void detachesAllCloudPanelsAndRestoresTheirLocationAndVisibility() throws Exception
	{
		JPanel root = new JPanel();
		JPanel parent = new JPanel();
		JPanel cloud = cloud();
		JPanel secondCloud = cloud();
		JPanel hiddenCloud = cloud();
		hiddenCloud.setVisible(false);
		JLabel before = new JLabel("before");
		JLabel after = new JLabel("after");
		parent.add(before);
		parent.add(cloud);
		parent.add(secondCloud);
		parent.add(after);
		root.add(parent);
		root.add(hiddenCloud);
		CloudPanelController controller = controller();
		SwingUtilities.invokeAndWait(() -> controller.start(root));
		drainEvents();
		assertNull(cloud.getParent());
		assertNull(secondCloud.getParent());
		assertNull(hiddenCloud.getParent());
		assertEquals(2, parent.getComponentCount());
		SwingUtilities.invokeAndWait(controller::stop);
		assertSame(parent, cloud.getParent());
		assertEquals(1, parent.getComponentZOrder(cloud));
		assertEquals(2, parent.getComponentZOrder(secondCloud));
		assertTrue(cloud.isVisible());
		assertFalse(hiddenCloud.isVisible());
		assertEquals(0, parent.getContainerListeners().length);
	}

	@Test
	public void hidesLateAddedAndReattachedPanelsWithoutPolling() throws Exception
	{
		JPanel root = new JPanel();
		JPanel later = new JPanel();
		JPanel cloud = cloud();
		later.add(cloud);
		CloudPanelController controller = controller();
		SwingUtilities.invokeAndWait(() ->
		{
			controller.start(root);
			root.add(later);
		});
		drainEvents();
		assertNull(cloud.getParent());
		SwingUtilities.invokeAndWait(() -> later.add(cloud));
		drainEvents();
		assertNull(cloud.getParent());
		SwingUtilities.invokeAndWait(controller::stop);
		assertSame(later, cloud.getParent());
	}

	@Test
	public void stopCancelsPendingRemovalAcrossRestart() throws Exception
	{
		JPanel oldRoot = new JPanel();
		JPanel cloud = cloud();
		oldRoot.add(cloud);
		CloudPanelController controller = controller();
		SwingUtilities.invokeAndWait(() ->
		{
			controller.start(oldRoot);
			controller.stop();
			controller.start(new JPanel());
		});
		drainEvents();
		assertSame(oldRoot, cloud.getParent());
		assertTrue(cloud.isVisible());
		SwingUtilities.invokeAndWait(controller::stop);
	}

	private static CloudPanelController controller()
	{
		return new CloudPanelController(component -> "cloud".equals(component.getName()));
	}

	private static JPanel cloud()
	{
		JPanel panel = new JPanel();
		panel.setName("cloud");
		return panel;
	}

	private static void drainEvents() throws Exception
	{
		SwingUtilities.invokeAndWait(() -> { });
	}
}
