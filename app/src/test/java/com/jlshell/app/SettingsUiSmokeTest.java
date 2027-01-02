package com.jlshell.app;

import com.jlshell.core.service.AppSettingsService;
import com.jlshell.ui.support.UiThread;
import com.jlshell.ui.swing.SidebarLayout;
import com.jlshell.ui.swing.SwingMenuBridge;
import com.jlshell.ui.swing.SwingWorkbench;
import com.jlshell.ui.swing.idea.IdeaListPopup;
import com.jlshell.ui.view.MainWindow;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.api.io.TempDir;
import javax.swing.*;
import java.awt.Component;
import java.awt.Container;
import java.awt.Window;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;
import static org.junit.jupiter.api.Assertions.*;

/** 独立数据库中的真实设置保存与菜单导航；不读取用户配置或建立 SSH 连接。 */
@EnabledIfSystemProperty(named = "jlshell.ui.smoke", matches = "true")
class SettingsUiSmokeTest {
    @TempDir Path temporary;

    @Test void preservesApplyCancelAndOkWithSearchAndMenuNavigation() throws Exception {
        Path log = temporary.resolve("settings.log");
        Process process = new ProcessBuilder(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "--add-exports=java.desktop/sun.swing=ALL-UNNAMED",
                "--add-opens=java.desktop/sun.swing=ALL-UNNAMED",
                "--add-opens=java.desktop/javax.swing=ALL-UNNAMED",
                "-Duser.home=" + temporary.resolve("home"), "-Djlshell.ui.preview=true",
                "-Djlshell.ui.renderer=swing", "-Djlshell.dialog.review="+Path.of("..","ui","target","review").toAbsolutePath(), "-cp", System.getProperty("java.class.path"), Probe.class.getName())
                .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(process.waitFor(55, TimeUnit.SECONDS), () -> read(log));
            assertEquals(0, process.exitValue(), () -> read(log));
            assertTrue(read(log).contains("SETTINGS_UI_READY"), () -> read(log));
            assertFalse(read(log).contains("FlatLaf: Failed"), () -> read(log));
        } finally { if (process.isAlive()) process.destroyForcibly(); }
    }

    private static String read(Path path) {
        try { return Files.readString(path); } catch (Exception error) { return error.toString(); }
    }

    public static class Probe {
        static MainWindow main;
        static Object owner;
        static <T> T fx(Supplier<T> action) throws Exception {
            return UiThread.supplyAsync(action).get(10, TimeUnit.SECONDS);
        }
        static <T> T edt(Supplier<T> action) throws Exception {
            var result = new CompletableFuture<T>();
            SwingUtilities.invokeLater(() -> {
                try { result.complete(action.get()); } catch (Throwable error) { result.completeExceptionally(error); }
            });
            return result.get(10, TimeUnit.SECONDS);
        }
        static Object field(Object object, String name) throws ReflectiveOperationException {
            var field = object.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(object);
        }
        static Component named(Component component, String name) {
            if (name.equals(component.getName())) return component;
            if (component instanceof Container parent) for (Component child : parent.getComponents()) {
                Component result = named(child, name);
                if (result != null) return result;
            }
            return null;
        }
        static JDialog settings() throws Exception {
            for (int attempt = 0; attempt < 100; attempt++) {
                JDialog result = edt(() -> {
                    for (Window window : Window.getWindows()) if (window instanceof JDialog dialog
                            && dialog.isShowing() && "jlshell.settings".equals(dialog.getName())) return dialog;
                    return null;
                });
                if (result != null) return result;
                Thread.sleep(50);
            }
            throw new AssertionError("Settings window did not open");
        }
        static CompletableFuture<Void> open() {
            var result = new CompletableFuture<Void>();
            com.jlshell.ui.support.UiThread.run(() -> {
                try { main.openPreferences(owner).whenComplete((ignored, error) -> {
                    if (error == null) result.complete(null); else result.completeExceptionally(error);
                }); }
                catch (Throwable error) { result.completeExceptionally(error); }
            });
            return result;
        }
        static void awaitPage(JDialog dialog, String query) throws Exception {
            int index = switch (query) {
                case "通用" -> 0; case "账号" -> 1; case "终端" -> 2; case "导入" -> 3;
                case "API" -> 4; case "插件" -> 5; case "快捷键" -> 6; case "关于" -> 7;
                case "毛玻璃" -> 8;
                default -> throw new IllegalArgumentException(query);
            };
            for (int attempt = 0; attempt < 200; attempt++) {
                if (edt(() -> { Component page = named(dialog, "settings.nativePage." + index);
                    return page != null && page.isShowing(); })) return;
                Thread.sleep(25);
            }
            throw new AssertionError("Settings page did not load: " + query);
        }

        static void editTimeout(JDialog dialog, String value) throws Exception {
            edt(() -> { ((JTextField)named(dialog,"settings-connection-timeout")).setText(value); return null; });
            fx(() -> null); edt(() -> null);
        }

        static boolean applyEnabled(JDialog dialog) throws Exception {
            return edt(() -> ((JButton) named(dialog, "settings.apply")).isEnabled());
        }
        static void click(JDialog dialog, String name) throws Exception {
            edt(() -> { ((JButton) named(dialog, name)).doClick(); return null; });
        }
        public static void main(String[] args) {
            try { verify(); System.exit(0); }
            catch (Throwable error) { error.printStackTrace(); System.exit(2); }
        }
        @SuppressWarnings({"rawtypes","unchecked"})
        static void verifyPickers(JDialog dialog,String theme) throws Exception {
            for(String id:List.of("settings-theme","settings-ui-font")) {
                JComboBox box=edt(()->(JComboBox)named(dialog,id));
                edt(()->{box.showPopup();return null;});Thread.sleep(150);
                JWindow popup=edt(()->{
                    var model=(javax.swing.plaf.basic.BasicComboPopup)box.getUI().getAccessibleChild(box,0);
                    JList list=model.getList();JWindow window=(JWindow)SwingUtilities.getWindowAncestor(list);
                    assertEquals("settings.comboWindow",window.getName());assertTrue(window.isShowing());
                    assertTrue(window.getContentPane().getName().equals("idea.popupSurface"));
                    if(id.equals("settings-ui-font")) {
                        Component closed=box.getRenderer().getListCellRendererComponent(list,"Menlo",-1,false,false);
                        assertEquals(UIManager.getFont("defaultFont").getFamily(),closed.getFont().getFamily(),"Closed picker must keep interface font");
                        boolean groups=false;
                        for(int i=0;i<box.getItemCount();i++) {
                            Component row=box.getRenderer().getListCellRendererComponent(list,box.getItemAt(i),i,true,false);
                            if(row instanceof JComponent component&&component.getClientProperty("jlshell.fontGroup")!=null) {
                                groups=true;list.setSelectedIndex(i);list.ensureIndexIsVisible(Math.min(box.getItemCount()-1,i+4));
                            }
                            if("Menlo".equals(box.getItemAt(i))) {
                                JLabel sample=NativeSettingsProbe.all(row,JLabel.class).getFirst();
                                // 字体只在真实绘制时加载，测量列表行不能预加载整个系统字体库。
                                sample.setSize(220, 28);
                                var image = new java.awt.image.BufferedImage(220, 28, java.awt.image.BufferedImage.TYPE_INT_ARGB);
                                var graphics = image.createGraphics();
                                try { sample.paint(graphics); } finally { graphics.dispose(); }
                                assertEquals(new java.awt.Font("Menlo",0,13).getFamily(),sample.getFont().getFamily());
                            }
                        }
                        Component symbols=box.getRenderer().getListCellRendererComponent(list,"Wingdings",2,true,false);
                        assertEquals(UIManager.getFont("defaultFont").getFamily(),NativeSettingsProbe.all(symbols,JLabel.class).getFirst().getFont().getFamily(),"Symbol font names must remain readable");
                        assertTrue(groups,"Font menu must contain font-type groups");
                    }return window;
                });
                edt(()->{
                    var root=popup.getRootPane();var image=new java.awt.image.BufferedImage(root.getWidth()*2,root.getHeight()*2,java.awt.image.BufferedImage.TYPE_INT_ARGB);
                    var graphics=image.createGraphics();graphics.scale(2,2);root.printAll(graphics);graphics.dispose();
                    try{javax.imageio.ImageIO.write(image,"png",Path.of(System.getProperty("jlshell.dialog.review"),id+"-popup-"+theme+".png").toFile());}catch(Exception error){throw new RuntimeException(error);}
                    box.hidePopup();return null;
                });
            }
        }
        static void verifyTerminalFontPreview(JDialog dialog) throws Exception {
            edt(()->{((JTextField)named(dialog,"settings.search")).setText("终端");return null;});
            awaitPage(dialog, "终端");
            int originalHeight=edt(()->(Integer)((JComponent)named(dialog,"settings-terminal-preview")).getClientProperty("terminal.previewLineHeight"));
            edt(()->{((JSpinner)named(dialog,"settings-terminal-spacing")).setValue(1.6);return null;});
            fx(()->null);edt(()->null);
            edt(()->{
                var preview=(JComponent)named(dialog,"settings-terminal-preview");
                assertTrue((Integer)preview.getClientProperty("terminal.previewLineHeight")>originalHeight,"Line spacing must immediately change preview baselines");
                return null;
            });
            String family=edt(()->{
                JComboBox<?> chinese=(JComboBox<?>)named(dialog,"settings-terminal-chinese-font");
                String selected=chinese.getItemCount()>1?String.valueOf(chinese.getItemAt(1)):String.valueOf(chinese.getItemAt(0));
                chinese.setSelectedItem(selected);return chinese.getSelectedIndex()>0?selected:"";
            });
            fx(()->null);edt(()->null);
            edt(()->{
                var profile=(com.jlshell.core.model.FontProfile)((JComponent)named(dialog,"settings-terminal-preview")).getClientProperty("terminal.previewProfile");
                assertEquals(family,profile.chineseFamily());assertEquals(1.6,profile.lineSpacing());return null;
            });
            DialogUiSmokeTest.Probe.capture(dialog,"settings-terminal-cjk-spacing");
            click(dialog,"settings.apply");fx(()->null);edt(()->null);
            var persisted=(AppSettingsService)field(main,"appSettingsService");
            assertEquals(family,fx(()->persisted.get("terminal.font.chineseFamily","")));
            assertEquals("1.6",fx(()->persisted.get("terminal.font.lineSpacing","")));
        }

        static void verifyLogHighlightSettings(JDialog dialog) throws Exception {
            var persisted=(AppSettingsService)field(main,"appSettingsService");
            String key=com.jlshell.terminal.model.TerminalHighlightConfig.SETTINGS_KEY;
            edt(() -> { ((JCheckBox)named(dialog,"settings-highlight-enabled")).doClick(); return null; });
            fx(() -> null); edt(() -> null);
            assertTrue(applyEnabled(dialog));
            click(dialog,"settings.apply"); fx(() -> null); edt(() -> null);
            assertFalse(fx(() -> com.jlshell.terminal.model.TerminalHighlightConfig.parse(persisted.get(key,"")).enabled()));
            edt(() -> { ((JTextField)named(dialog,"settings-highlight-expression")).setText("["); return null; });
            fx(() -> null); click(dialog,"settings-highlight-save"); fx(() -> null); edt(() -> null);
            // Default rule uses regex: malformed drafts show an error and cannot enter saved rules.
            assertFalse(edt(() -> ((JLabel)named(dialog,"settings-highlight-error")).getText().isBlank()));
            edt(() -> { ((JTextField)named(dialog,"settings-highlight-expression")).setText("UPLOAD_FAILED"); return null; });
            fx(() -> null); click(dialog,"settings-highlight-save"); fx(() -> null); edt(() -> null);
            click(dialog,"settings.apply"); fx(() -> null);
            assertEquals("UPLOAD_FAILED",fx(() -> com.jlshell.terminal.model.TerminalHighlightConfig.parse(persisted.get(key,"")).rules().getFirst().expression()));
            assertFalse(applyEnabled(dialog));
            edt(() -> {
                ((JCheckBox)named(dialog,"settings-highlight-enabled")).doClick();
                ((JTextField)named(dialog,"settings-highlight-sample")).setText("INFO connected | WARN slow query | UPLOAD_FAILED");
                return null;
            });
            fx(() -> null); edt(() -> null);
            edt(() -> {
                JComponent enabled=(JComponent)named(dialog,"settings-highlight-enabled");
                JScrollPane scroll=(JScrollPane)SwingUtilities.getAncestorOfClass(JScrollPane.class,enabled);
                java.awt.Point point=SwingUtilities.convertPoint(enabled,0,0,scroll.getViewport().getView());
                scroll.getVerticalScrollBar().setValue(Math.max(0,point.y-65));
                return null;
            });
            Thread.sleep(150);
            edt(() -> {
                var preview = (JTextPane) named(dialog, "settings-highlight-preview");
                int match = preview.getText().indexOf("UPLOAD_FAILED");
                assertTrue(match >= 0);
                assertEquals(java.awt.Color.decode("#F87171"), javax.swing.text.StyleConstants.getForeground(
                        preview.getStyledDocument().getCharacterElement(match).getAttributes()),
                        "Native preview must display the configured color");
                return null;
            });
            DialogUiSmokeTest.Probe.capture(dialog,"settings-log-highlights");
            assertTrue(applyEnabled(dialog));
            assertFalse(fx(() -> com.jlshell.terminal.model.TerminalHighlightConfig.parse(persisted.get(key,"")).enabled()),
                    "Draft changes must not write settings before Apply/OK");
        }

        static void verifyTerminalPreferences() throws Exception {
            var fonts = (com.jlshell.core.service.FontProfileService)field(main, "fontProfileService");
            var settings = (AppSettingsService)field(main, "appSettingsService");
            var i18n = (com.jlshell.ui.service.I18nService)field(main, "i18nService");
            var themes = (com.jlshell.ui.theme.ThemeService)field(main, "themeService");
            // Match TerminalWorkspaceView's shorter overload, which has no shortcut registry.
            var finished = fx(() -> com.jlshell.ui.dialog.PreferencesDialog.show(null, fonts, settings, i18n,
                    themes, null, null, null, com.jlshell.ui.dialog.PreferencesDialog.TAB_TERMINAL));
            JDialog dialog = settings();
            awaitPage(dialog, "终端");
            edt(() -> {
                ((JTextField)named(dialog, "settings.search")).setText("快捷键");
                return null;
            });
            awaitPage(dialog, "快捷键");
            edt(() -> {
                var rows = (JPanel)named(dialog, "settings.actionsTree");
                assertTrue(rows.getComponentCount() > 3);
                var filter = (JTextField)named(dialog, "settings-shortcuts-search");
                filter.setText("no-such-shortcut-fixture");
                filter.setText("");
                assertTrue(rows.getComponentCount() > 3);
                return null;
            });
            click(dialog, "settings.cancel");
            finished.get(10, TimeUnit.SECONDS);
        }

        static void verifyFileChooser(JDialog owner, String theme) throws Exception {
            var folder = Files.createDirectories(Path.of(System.getProperty("user.home"), "Images"));
            var files = new java.io.File[]{folder.resolve("sample.png").toFile(), folder.resolve("demo.jpg").toFile()};
            for (var file : files) Files.writeString(file.toPath(), "");
            class Picker extends JFileChooser {
                Picker() { super(folder.toFile()); }
                JDialog prepare() { return createDialog(owner); }
            }
            Picker chooser = edt(Picker::new);
            var dialog = edt(() -> {
                chooser.setDialogTitle("添加图片");
                chooser.setMultiSelectionEnabled(true);
                chooser.setFileFilter(new javax.swing.filechooser.FileNameExtensionFilter("PNG / JPEG", "png", "jpg"));
                var window = chooser.prepare();
                assertTrue(SwingUtilities.isDescendingFrom(chooser, window));
                assertNotNull(named(window, "dialog.header"));
                assertEquals("添加图片", ((JLabel)named(window, "dialog.title")).getText());
                assertTrue(chooser.accept(files[0]));
                assertEquals("sample.png", chooser.getName(files[0]));
                assertEquals("Images", chooser.getName(folder.toFile()));
                assertFalse(chooser.accept(folder.resolve("readme.txt").toFile()));
                chooser.setSelectedFiles(files);
                assertArrayEquals(files, chooser.getSelectedFiles());
                return window;
            });
            try { DialogUiSmokeTest.Probe.capture(dialog, "settings-images-" + theme); }
            finally { edt(() -> { dialog.dispose(); return null; }); }
        }

        static void verifyCachedPageThemes(JDialog dialog) throws Exception {
            List<String> queries=List.of("账号","毛玻璃","终端","导入","API","插件","快捷键","关于");
            java.util.Map<String,Component> retained=new java.util.HashMap<>();
            for(String theme:List.of("Dark","Light")) {
                edt(()->{((JTextField)named(dialog,"settings.search")).setText("通用");return null;});
                awaitPage(dialog, "通用");
                edt(() -> {
                    ((JComboBox<?>)named(dialog, "settings-theme")).setSelectedItem(theme);
                    ((JComboBox<?>)named(dialog, "settings-accent")).setSelectedItem(com.jlshell.ui.theme.AccentColor.VIOLET);
                    return null;
                });
                fx(()->null);click(dialog,"settings.apply");fx(()->null);edt(()->null);
                edt(()->{
                    JComponent footer=(JComponent)named(dialog,"settings.footer");
                    var image=new java.awt.image.BufferedImage(footer.getWidth(),footer.getHeight(),java.awt.image.BufferedImage.TYPE_INT_RGB);
                    var graphics=image.createGraphics();footer.printAll(graphics);graphics.dispose();
                    assertEquals(com.jlshell.ui.swing.SwingTheme.color("border").getRGB(),image.getRGB(footer.getWidth()/2,0),"Footer separator must follow "+theme);
                    return null;
                });
                verifyFileChooser(dialog, theme);
                for(String query:queries) {
                    edt(()->{((JTextField)named(dialog,"settings.search")).setText(query);return null;});
                    awaitPage(dialog, query);
                    if (query.equals("毛玻璃")) edt(() -> {
                        assertTrue(((JLabel) named(dialog, "settings.breadcrumb")).getText().contains("外观与行为"));
                        assertNotNull(named(dialog, "terminal.glass.chrome"));
                        assertNotNull(named(dialog, "terminal.opacity"));
                        return null;
                    });
                    if (query.equals("终端")) edt(() -> {
                        assertNull(named(dialog, "terminal.glass.chrome"));
                        assertNull(named(dialog, "terminal.opacity"));
                        return null;
                    });
                    if (query.equals("API")) {
                        edt(() -> {
                            var search = (JTextField) named(dialog, "settings-api-search");
                            search.setText("session.connect");
                            assertTrue(((JTextPane)named(dialog, "settings-api-documentation")).getText().contains("session.connect"));
                            search.setText("");
                            return null;
                        });
                        DialogUiSmokeTest.Probe.capture(dialog, "settings-api-" + theme);
                    }
                    if (query.equals("终端")) {
                        edt(() -> {
                            var list = (JList<?>)named(dialog, "terminal.colorSchemes");
                            var inner = (JScrollPane)SwingUtilities.getAncestorOfClass(JScrollPane.class, list);
                            var outer = (JScrollPane)SwingUtilities.getAncestorOfClass(JScrollPane.class, inner);
                            var point = SwingUtilities.convertPoint(list, 0, 0, outer.getViewport().getView());
                            outer.getVerticalScrollBar().setValue(Math.max(0, point.y - 150));
                            return null;
                        });
                        DialogUiSmokeTest.Probe.capture(dialog, "settings-schemes-" + theme);
                    }
                    if(query.equals("关于")) edt(()->{
                        DialogUiSmokeTest.Probe.assertAboutComplete(dialog,"settings.nativePage.7");
                        var size=dialog.getSize();dialog.setSize(900,640);dialog.validate();
                        DialogUiSmokeTest.Probe.assertAboutComplete(dialog,"settings.nativePage.7");
                        dialog.setSize(size);dialog.validate();return null;
                    });
                    edt(()->{
                        JComponent page=NativeSettingsProbe.all(dialog,JComponent.class).stream()
                            .filter(c->c.getName()!=null&&c.getName().startsWith("settings.nativePage.")&&c.isShowing()).findFirst().orElseThrow();
                        if(retained.containsKey(query))assertSame(retained.get(query),page,"Theme refresh must retain page editors");
                        retained.put(query,page);
                        for(JViewport viewport:NativeSettingsProbe.all(page,JViewport.class))
                            assertEquals(UIManager.getColor("Viewport.background"),viewport.getBackground(),query+" retains stale viewport background after switching to "+theme);
                        for(JTextField field:NativeSettingsProbe.all(page,JTextField.class))
                            assertEquals(UIManager.getColor("TextField.foreground"),field.getForeground(),query+" retains stale text color");
                        return null;
                    });
                    if(query.equals("账号"))DialogUiSmokeTest.Probe.capture(dialog,"settings-account-switched-"+theme.toLowerCase());
                }
            }
        }
        static void verifyImport(JDialog dialog) throws Exception {
            var i18n=(com.jlshell.ui.service.I18nService)field(main,"i18nService");
            edt(()->{NativeSettingsProbe.button(dialog,i18n.get("import.manual.addRow")).doClick();return null;});fx(()->null);edt(()->null);
            JTable table=edt(()->(JTable)named(dialog,"settings.importTable"));assertNotNull(table);
            int row=edt(()->table.getRowCount()-1);
            edt(()->{table.getModel().setValueAt("native-table-fixture",row,1);table.getModel().setValueAt("fixture-password",row,6);return null;});fx(()->null);edt(()->null);
            edt(()->{assertEquals("native-table-fixture",table.getValueAt(row,1));assertEquals("•••", ((JLabel) table.prepareRenderer(table.getCellRenderer(row,6), row,6)).getText());
                assertTrue(table.editCellAt(row,6));assertEquals("fixture-password",new String(((JPasswordField)table.getEditorComponent()).getPassword()));table.getCellEditor().cancelCellEditing();
                NativeSettingsProbe.button(dialog,i18n.get("import.manual.pasteJson")).doClick();return null;});
            JDialog paste=DialogUiSmokeTest.Probe.window("jlshell.import.popup");
            edt(()->{NativeSettingsProbe.assertNative(paste);NativeSettingsProbe.all(paste,JTextArea.class).stream().filter(JTextArea::isEditable).findFirst().orElseThrow()
                .setText("[{\"name\":\"json-fixture\",\"host\":\"127.0.0.1\",\"port\":22,\"user\":\"fixture\",\"authType\":\"PASSWORD\"}]");return null;});fx(()->null);
            edt(()->{NativeSettingsProbe.button(paste,i18n.get("import.button.import")).doClick();return null;});fx(()->null);edt(()->null);
            assertFalse(edt(paste::isShowing));
            edt(()->{assertEquals(1,table.getRowCount());assertEquals("json-fixture",table.getValueAt(0,1));return null;});
        }
        static void verifyFolderAndShareForms() throws Exception {
            var prompt = MainWindow.class.getDeclaredMethod("promptFolderName", Object.class, String.class, String.class);
            prompt.setAccessible(true);
            var result = new CompletableFuture<Object>();
            com.jlshell.ui.support.UiThread.run(() -> {
                try { ((CompletableFuture<?>) prompt.invoke(main, owner, "重命名分组", "原分组")).whenComplete((value, error) -> {
                    if (error == null) result.complete(value); else result.completeExceptionally(error);
                }); }
                catch (Throwable error) { result.completeExceptionally(error); }
            });
            JDialog folder = DialogUiSmokeTest.Probe.window("jlshell.folder.name");
            edt(() -> {
                NativeSettingsProbe.assertNative(folder);
                ((JTextField)named(folder, "folder.name")).setText("  服务器分组  ");
                return null;
            });
            fx(() -> null); edt(() -> null);
            DialogUiSmokeTest.Probe.capture(folder, "folder-name-swing");
            click(folder, "dialog.ok");
            assertEquals("服务器分组", result.get(10, TimeUnit.SECONDS));
            var share = MainWindow.class.getDeclaredMethod("showConnectionShareDialog", Object.class, com.jlshell.ui.model.ConnectionFormData.class);
            share.setAccessible(true);
            var closed = new CompletableFuture<Void>();
            com.jlshell.ui.support.UiThread.run(() -> {
                try { share.invoke(main, owner, com.jlshell.ui.model.ConnectionFormData.empty("test")); closed.complete(null); }
                catch (Throwable error) { closed.completeExceptionally(error); }
            });
            JDialog export = DialogUiSmokeTest.Probe.window("jlshell.connection.share.export");
            edt(() -> {
                NativeSettingsProbe.assertNative(export);
                assertFalse(((JTextField)named(export,"connection.share.code")).getText().isBlank());
                assertFalse(((JTextArea)named(export,"connection.share.preview")).getText().isBlank());
                return null;
            });
            DialogUiSmokeTest.Probe.capture(export,"connection-share-swing");
            click(export,"dialog.cancel"); closed.get(10,TimeUnit.SECONDS);
        }

        private static void checkLayoutMenus(SwingWorkbench workbench, SwingMenuBridge.Item viewMenu) throws ReflectiveOperationException {
            var choices = viewMenu.children().stream().filter(row -> "连接列表布局".equals(row.text()))
                    .findFirst().orElseThrow().children();
            assertEquals(List.of("A · 行尾协议", "B · 双行摘要", "C · 协议分组"),
                    choices.stream().map(SwingMenuBridge.Item::text).toList());
            assertEquals(List.of(true, false, false), choices.stream().map(SwingMenuBridge.Item::checked).toList());
            choices.get(1).action().run();

            ((JButton) named(workbench.frame(), "connections.more")).doClick(0);
            IdeaListPopup popup = java.util.Arrays.stream(Window.getWindows())
                    .map(window -> named(window, "idea.listPopup"))
                    .filter(component -> component instanceof IdeaListPopup && component.isShowing())
                    .map(IdeaListPopup.class::cast).findFirst().orElseThrow();
            try {
                @SuppressWarnings("unchecked") var rows = (JList<IdeaListPopup.Row>) named(popup, "popup.list");
                var layoutRow = rows.getModel().getElementAt(0);
                assertEquals("连接列表布局", layoutRow.title());
                assertEquals("排序方式", rows.getModel().getElementAt(1).title());
                assertEquals(List.of("", "✓", ""), layoutRow.children().stream().map(IdeaListPopup.Row::shortcut).toList());
                rows.setSelectedIndex(0);
                rows.getActionMap().get("RIGHT").actionPerformed(null);
                var child = (IdeaListPopup) field(popup, "child");
                assertTrue(child.isShowing());
                var list = (JList<?>) named(child, "popup.list");
                assertEquals(1, list.getSelectedIndex());
                list.setSelectedIndex(2);
                list.getActionMap().get("ENTER").actionPerformed(null);
                assertFalse(popup.isShowing());
            } finally {
                popup.setVisible(false);
            }
        }

        static void verify() throws Exception {
            java.util.Locale.setDefault(java.util.Locale.SIMPLIFIED_CHINESE);

            AppContext context = fx(() -> {
                AppContext result = new AppContext();
                main = result.getMainWindow();
                owner = null;

                main.showSwingWindow(owner, () -> {});
                return result;
            });
            @SuppressWarnings("unchecked")
            SwingWorkbench workbench = ((CompletableFuture<SwingWorkbench>) field(main, "swingWorkbench")).get(10, TimeUnit.SECONDS);
            edt(() -> { workbench.show(); return null; });
            fx(() -> {
                try {
                    var build = MainWindow.class.getDeclaredMethod("buildMenuBar");
                    build.setAccessible(true);
                    @SuppressWarnings("unchecked") var menus = (java.util.List<com.jlshell.ui.swing.SwingMenuBridge.Item>) build.invoke(main);
                    var viewMenu = menus.stream().filter(menu -> "视图".equals(menu.text())).findFirst().orElseThrow();
                    assertTrue(viewMenu.children().stream().anyMatch(item -> "恢复默认布局".equals(item.text()) && item.action() != null));
                    checkLayoutMenus(workbench, viewMenu);
                    var settings = menus.stream().filter(menu -> "设置".equals(menu.text())).findFirst().orElseThrow();
                    assertEquals(java.util.List.of("偏好设置...", "主题…", "透明与毛玻璃…", "终端字体与配色…", "快捷键…",
                                    "账号与同步…", "插件…", "导入连接…", "外部 API…"),
                            settings.children().stream().filter(item -> item.kind() != 1).map(item -> item.text()).toList());
                    assertEquals(2, settings.children().get(2).children().size());
                    var pluginMenu = menus.stream().filter(menu -> "插件".equals(menu.text())).findFirst().orElseThrow();
                    assertEquals("打开插件面板", pluginMenu.children().get(0).text());
                    assertTrue(pluginMenu.children().get(0).disabled());
                    assertEquals("管理插件", pluginMenu.children().get(1).text());
                    assertFalse(pluginMenu.children().get(1).disabled());
                    return null;
                } catch (ReflectiveOperationException error) { throw new RuntimeException(error); }
            });
            // 齿轮菜单从真实动态菜单快照构建，分隔线没有 text，也必须正常显示。
            edt(() -> {
                try {
                    var show = SwingWorkbench.class.getDeclaredMethod("showSettingsMenu");
                    show.setAccessible(true); show.invoke(workbench);
                } catch (Exception error) { throw new RuntimeException(error); }
                return null;
            });
            IdeaListPopup popup = null;
            for (int attempt = 0; attempt < 100 && popup == null; attempt++) {
                popup = edt(() -> {
                    for (Window window : Window.getWindows()) {
                        Component found = named(window, "idea.listPopup");
                        if (found instanceof IdeaListPopup p && p.isShowing()) return p;
                    }
                    return null;
                });
                if (popup == null) Thread.sleep(30);
            }
            assertNotNull(popup);
            IdeaListPopup menu = popup;
            edt(() -> {
                assertNotNull(UIManager.getColor("JLShell.textSelection"));
                @SuppressWarnings("unchecked") JList<IdeaListPopup.Row> list = (JList<IdeaListPopup.Row>) named(menu, "popup.list");
                int settingsIndex = -1, themeIndex = -1;
                for (int index = 0; index < list.getModel().getSize(); index++) {
                    var row = list.getModel().getElementAt(index);
                    if (row.shortcut().contains(",") || row.shortcut().equals("Ctrl+Alt+S")) settingsIndex = index;
                    if (!row.children().isEmpty() && row.title().contains("主题")) themeIndex = index;
                }
                assertTrue(settingsIndex >= 0);
                assertTrue(themeIndex >= 0);
                list.setSelectedIndex(themeIndex);
                list.getActionMap().get("RIGHT").actionPerformed(null);
                try {
                    IdeaListPopup child = (IdeaListPopup) field(menu, "child");
                    assertTrue(menu.isShowing() && child.isShowing());
                    JList<?> childList = (JList<?>) named(child, "popup.list");
                    childList.getActionMap().get("LEFT").actionPerformed(null);
                    assertFalse(child.isShowing());
                } catch (Exception error) { throw new RuntimeException(error); }
                menu.setVisible(false);
                MenuSelectionManager.defaultManager().clearSelectedPath();
                return null;
            });

            AppSettingsService persisted = (AppSettingsService) field(main, "appSettingsService");
            assertEquals("GROUPED", fx(() -> persisted.get(SidebarLayout.SETTING, "")));
            fx(() -> { persisted.set("ui.language", "zh_CN"); return null; });
            var finished = open();
            JDialog dialog = settings();
            assertFalse(finished.isDone(), "Callers must wait for settings to close");
            assertFalse(applyEnabled(dialog));
            verifyPickers(dialog,"dark");
            JDialog nativeSettings=dialog;
            assertEquals(SidebarLayout.GROUPED, edt(() ->
                    ((JComboBox<?>) named(nativeSettings, "settings-sidebar-layout")).getSelectedItem()));
            assertNotNull(edt(() -> named(nativeSettings,"settings-size-8-24")));
            edt(() -> {
                assertTrue(((JComponent)named(nativeSettings,"settings-theme")).getVisibleRect().height>0,
                        "The first setting must not be clipped under the breadcrumb");
                assertFalse(((JButton)named(nativeSettings,"settings.back")).isEnabled());
                assertFalse(((JButton)named(nativeSettings,"settings.forward")).isEnabled());
                assertEquals(named(nativeSettings,"settings-ui-font").getY(),named(nativeSettings,"settings-size-8-24").getY(),
                        "Font and size should share the same settings row");
                assertTrue(named(nativeSettings,"settings-connection-timeout").getWidth()<=100,
                        "Numeric settings should keep a compact editor width");
                return null;
            });
            DialogUiSmokeTest.Probe.capture(dialog,"settings-general-dark");
            edt(() -> {
                ((JComboBox<?>) named(nativeSettings, "settings-sidebar-layout")).setSelectedItem(SidebarLayout.COMPACT);
                return null;
            });
            editTimeout(dialog, "17");
            assertTrue(applyEnabled(dialog));
            click(dialog, "settings.apply");
            fx(() -> null);
            assertEquals("17", fx(() -> persisted.get("connection.timeout", "10")));
            assertEquals("COMPACT", fx(() -> persisted.get(SidebarLayout.SETTING, "")));
            assertTrue(edt(dialog::isShowing));
            editTimeout(dialog, "29");
            click(dialog, "settings.cancel");
            finished.get(10, TimeUnit.SECONDS);
            assertEquals("17", fx(() -> persisted.get("connection.timeout", "10")));

            finished = open();
            dialog = settings();
            editTimeout(dialog, "31");
            JDialog current = dialog;
            edt(() -> { ((JTextField) named(current, "settings.search")).setText("插件"); return null; });
            awaitPage(current, "插件");
            assertTrue(edt(() -> ((JLabel) named(current, "settings.breadcrumb")).getText().contains("插件")));
            click(dialog,"settings.back");
            assertTrue(edt(() -> ((JLabel)named(current,"settings.breadcrumb")).getText().contains("通用")));
            assertEquals("31",edt(() -> ((JTextField)named(current,"settings-connection-timeout")).getText()),
                    "History navigation must preserve unsaved settings");
            assertTrue(edt(() -> ((JButton)named(current,"settings.forward")).isEnabled()));
            click(dialog,"settings.forward");
            fx(() -> null);edt(() -> null);
            assertTrue(edt(() -> ((JLabel)named(current,"settings.breadcrumb")).getText().contains("插件")));

            edt(() -> {NativeSettingsProbe.assertNative(current);return null;});
            edt(() -> { ((JTextField) named(current, "settings.search")).setText("终端"); return null; });
            awaitPage(current, "终端");
            edt(() -> {NativeSettingsProbe.button(current,"新建").doClick();return null;});
            JDialog schemeEditor=DialogUiSmokeTest.Probe.window("jlshell.colors");
            edt(() -> {NativeSettingsProbe.assertNative(schemeEditor);return null;});
            assertFalse(edt(current::isEnabled),"Native color editor must block its settings owner");
            click(schemeEditor,"dialog.cancel");fx(() -> null);edt(() -> null);
            assertTrue(edt(current::isEnabled));
            click(dialog, "settings.ok");
            finished.get(10, TimeUnit.SECONDS);
            assertEquals("31", fx(() -> persisted.get("connection.timeout", "10")));
            assertFalse(edt(current::isShowing));
            finished=open(); dialog=settings();
            JDialog themed=dialog;
            edt(() -> { ((JComboBox<?>)named(themed,"settings-theme")).setSelectedItem("Light"); return null; });
            fx(() -> null);click(dialog,"settings.apply");fx(() -> null);edt(() -> null);
            DialogUiSmokeTest.Probe.capture(dialog,"settings-general-light");
            verifyPickers(dialog,"light");
            for(String query:List.of("账号","终端","导入","API","插件","快捷键","关于")) {
                edt(() -> { ((JTextField)named(themed,"settings.search")).setText(query); return null; });
                awaitPage(themed, query);
                edt(() -> {NativeSettingsProbe.assertNative(themed);return null;});
                if(query.equals("导入"))verifyImport(themed);
                DialogUiSmokeTest.Probe.capture(dialog,"settings-page-"+query);
            }
            verifyCachedPageThemes(dialog);
            verifyTerminalFontPreview(dialog);
            verifyLogHighlightSettings(dialog);
            click(dialog,"settings.cancel");finished.get(10,TimeUnit.SECONDS);
            assertFalse(fx(() -> com.jlshell.terminal.model.TerminalHighlightConfig.parse(
                    persisted.get(com.jlshell.terminal.model.TerminalHighlightConfig.SETTINGS_KEY, "")).enabled()),
                    "Cancel must discard the un-applied highlight toggle");
            verifyTerminalPreferences();
            verifyFolderAndShareForms();
            edt(() -> { workbench.close(); return null; });
            fx(() -> { context.close(); return null; });
            System.out.println("SETTINGS_UI_READY: submenu navigation, search, Apply/Cancel/OK, nested FX/EDT loops verified");
        }
    }
}
