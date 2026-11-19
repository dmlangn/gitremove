package com.gitmov.ui;

import com.gitmov.core.CredentialContext;
import com.gitmov.core.GitCommandRunner;
import com.gitmov.core.GitUrlParser;
import com.gitmov.core.MigrationEventListener;
import com.gitmov.core.MigrationService;
import com.gitmov.core.WorkspaceStateStore;
import com.gitmov.model.AuthConfig;
import com.gitmov.model.BranchWorktree;
import com.gitmov.model.GitResult;
import com.gitmov.model.MigrationConfig;

import javax.swing.BorderFactory;
import javax.swing.ButtonGroup;
import javax.swing.JButton;
import javax.swing.JFileChooser;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JPasswordField;
import javax.swing.JRadioButton;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTable;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.JDialog;
import javax.swing.JList;
import javax.swing.JTabbedPane;
import javax.swing.DefaultListModel;
import javax.swing.ListSelectionModel;
import javax.swing.SwingWorker;
import javax.swing.WindowConstants;
import javax.swing.table.DefaultTableCellRenderer;
import java.awt.BorderLayout;
import java.awt.CardLayout;
import java.awt.Dimension;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Toolkit;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public final class MainFrame extends JFrame implements MigrationEventListener {
    private final JTextField sourceUrl = new JTextField();
    private final JTextField sourceMirrorPath = new JTextField();
    private final JRadioButton sourceUrlMode = new JRadioButton("URL", true);
    private final JRadioButton sourceMirrorMode = new JRadioButton("本地 mirror");
    private final JTextField targetUrl = new JTextField();
    private final JTextField workspace = new JTextField(Paths.get(System.getProperty("user.home"), "gitmov-workspaces").toString());
    private final AuthPanel sourceAuth = new AuthPanel("旧仓库认证");
    private final AuthPanel targetAuth = new AuthPanel("新仓库认证");
    private final JTextField authorName = new JTextField("GitLab Migration");
    private final JTextField authorEmail = new JTextField("gitmov@example.invalid");
    private final JLabel gitStatus = new JLabel("Git: 未检查");
    private final JLabel operationStatus = new JLabel("就绪");
    private final BranchTableModel tableModel = new BranchTableModel();
    private final JTable table = new JTable(tableModel);
    private final JComboBox<BranchWorktree> currentRef = new JComboBox<BranchWorktree>();
    private final JTextArea log = new JTextArea();
    private MigrationService migration;
    private boolean busy;

    public MainFrame() {
        super("GitLab 仓库迁移工具");
        setDefaultCloseOperation(WindowConstants.DO_NOTHING_ON_CLOSE);
        setSize(new Dimension(1200, 800));
        setLocationRelativeTo(null);
        buildUi();
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent e) {
                if (migration != null) migration.close();
                dispose();
            }
        });
    }

    private void buildUi() {
        JPanel config = new JPanel(new GridBagLayout());
        config.setBorder(BorderFactory.createTitledBorder("迁移配置"));
        GridBagConstraints c = new GridBagConstraints();
        c.insets = new Insets(3, 4, 3, 4);
        c.fill = GridBagConstraints.HORIZONTAL;
        c.weightx = 0;
        addRow(config, c, 0, "旧仓库来源", sourceInputPanel(), null);
        addRow(config, c, 1, "新仓库 URL", targetUrl, null);
        addRow(config, c, 2, "工作目录", workspace, browseButton());
        addRow(config, c, 3, "源认证", sourceAuth, null);
        addRow(config, c, 4, "目标认证", targetAuth, null);
        addRow(config, c, 5, "提交者姓名", authorName, null);
        addRow(config, c, 6, "提交者邮箱", authorEmail, null);
        JPanel actions = new JPanel(new FlowLayout(FlowLayout.LEFT));
        JButton check = new JButton("检查连接");
        JButton prepare = new JButton("准备镜像");
        JButton restore = new JButton("恢复工作空间");
        JButton migrate = new JButton("开始迁移");
        JButton retry = new JButton("重试选中");
        JButton edit = new JButton("编辑引用");
        JButton viewChanges = new JButton("查看已修改文件");
        JButton mergeFrom = new JButton("将选中修改合入当前");
        JButton mergeTo = new JButton("将当前修改合入选中");
        JButton export = new JButton("导出报告");
        JButton clearLog = new JButton("清空日志");
        JButton cleanup = new JButton("清理工作区");
        actions.add(check); actions.add(prepare); actions.add(restore); actions.add(migrate); actions.add(retry);
        actions.add(edit); actions.add(new JLabel("当前引用:")); actions.add(currentRef);
        actions.add(viewChanges); actions.add(mergeFrom); actions.add(mergeTo);
        actions.add(export); actions.add(clearLog); actions.add(cleanup);
        actions.add(gitStatus); actions.add(operationStatus);

        check.addActionListener(e -> checkConnection());
        prepare.addActionListener(e -> prepare());
        restore.addActionListener(e -> restoreWorkspace());
        migrate.addActionListener(e -> migrate());
        retry.addActionListener(e -> retrySelected());
        edit.addActionListener(e -> editSelected());
        viewChanges.addActionListener(e -> viewCommittedFiles());
        mergeFrom.addActionListener(e -> mergeSelectedIntoCurrent());
        mergeTo.addActionListener(e -> mergeCurrentIntoSelected());
        export.addActionListener(e -> exportReport());
        clearLog.addActionListener(e -> clearLog());
        cleanup.addActionListener(e -> cleanupWorkspace());
        JPanel top = new JPanel(new BorderLayout());
        top.add(config, BorderLayout.CENTER);
        top.add(actions, BorderLayout.SOUTH);

        table.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        table.setAutoCreateRowSorter(true);
        table.setFillsViewportHeight(true);
        table.getColumnModel().getColumn(4).setPreferredWidth(300);
        table.getColumnModel().getColumn(5).setPreferredWidth(350);
        table.getColumnModel().getColumn(4).setCellRenderer(new javax.swing.table.DefaultTableCellRenderer() {
            @Override public java.awt.Component getTableCellRendererComponent(JTable table, Object value, boolean selected, boolean focus, int row, int column) {
                java.awt.Component component = super.getTableCellRendererComponent(table, value, selected, focus, row, column);
                setToolTipText(value == null ? null : value.toString());
                return component;
            }
        });
        JScrollPane tableScroll = new JScrollPane(table);
        tableScroll.setBorder(BorderFactory.createTitledBorder("分支和标签"));
        log.setEditable(false);
        log.setLineWrap(false);
        log.setFont(new java.awt.Font("Monospaced", java.awt.Font.PLAIN, 12));
        JScrollPane logScroll = new JScrollPane(log);
        logScroll.setBorder(BorderFactory.createTitledBorder("实时日志"));
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT, tableScroll, logScroll);
        split.setResizeWeight(0.7);

        setLayout(new BorderLayout(6, 6));
        add(top, BorderLayout.NORTH);
        add(split, BorderLayout.CENTER);
    }

    private JPanel sourceInputPanel() {
        JPanel panel = new JPanel(new BorderLayout(4, 0));
        JPanel modes = new JPanel(new FlowLayout(FlowLayout.LEFT, 2, 0));
        ButtonGroup group = new ButtonGroup();
        group.add(sourceUrlMode);
        group.add(sourceMirrorMode);
        modes.add(sourceUrlMode);
        modes.add(sourceMirrorMode);
        JPanel cards = new JPanel(new CardLayout());
        cards.add(sourceUrl, "url");
        JPanel mirror = new JPanel(new BorderLayout(3, 0));
        mirror.add(sourceMirrorPath, BorderLayout.CENTER);
        JButton browse = new JButton("选择");
        browse.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser(sourceMirrorPath.getText());
            chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) {
                sourceMirrorPath.setText(chooser.getSelectedFile().getAbsolutePath());
            }
        });
        mirror.add(browse, BorderLayout.EAST);
        cards.add(mirror, "mirror");
        sourceUrlMode.addActionListener(e -> ((CardLayout) cards.getLayout()).show(cards, "url"));
        sourceMirrorMode.addActionListener(e -> ((CardLayout) cards.getLayout()).show(cards, "mirror"));
        panel.add(modes, BorderLayout.WEST);
        panel.add(cards, BorderLayout.CENTER);
        return panel;
    }

    private JButton browseButton() {
        JButton button = new JButton("选择");
        button.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser(workspace.getText());
            chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
            if (chooser.showOpenDialog(this) == JFileChooser.APPROVE_OPTION) workspace.setText(chooser.getSelectedFile().getAbsolutePath());
        });
        return button;
    }

    private void addRow(JPanel panel, GridBagConstraints base, int row, String label, java.awt.Component field, JButton extra) {
        GridBagConstraints left = (GridBagConstraints) base.clone();
        left.gridx = 0; left.gridy = row; left.weightx = 0; left.gridwidth = 1;
        panel.add(new JLabel(label), left);
        GridBagConstraints middle = (GridBagConstraints) base.clone();
        middle.gridx = 1; middle.gridy = row; middle.weightx = 1; middle.gridwidth = extra == null ? 2 : 1;
        panel.add(field, middle);
        if (extra != null) {
            GridBagConstraints right = (GridBagConstraints) base.clone();
            right.gridx = 2; right.gridy = row; right.weightx = 0; right.gridwidth = 1;
            panel.add(extra, right);
        }
    }

    private MigrationConfig readConfig() {
        boolean localMirror = sourceMirrorMode.isSelected();
        if (!localMirror && sourceUrl.getText().trim().isEmpty()) throw new IllegalArgumentException("请填写旧仓库 URL");
        if (localMirror && sourceMirrorPath.getText().trim().isEmpty()) throw new IllegalArgumentException("请选择本地 mirror 目录");
        if (targetUrl.getText().trim().isEmpty()) throw new IllegalArgumentException("请填写新仓库 URL");
        if (!localMirror) GitUrlParser.normalize(sourceUrl.getText());
        GitUrlParser.normalize(targetUrl.getText());
        if (authorName.getText().trim().isEmpty() || authorEmail.getText().trim().isEmpty()) throw new IllegalArgumentException("提交者姓名和邮箱不能为空");
        AuthConfig source = localMirror ? sourceAuth.getOptionalAuthConfig() : sourceAuth.getAuthConfig();
        AuthConfig target = targetAuth.getAuthConfig();
        return new MigrationConfig(localMirror ? com.gitmov.model.MigrationConfig.SourceMode.LOCAL_MIRROR : com.gitmov.model.MigrationConfig.SourceMode.URL,
                sourceUrl.getText(), localMirror ? Paths.get(sourceMirrorPath.getText().trim()) : null,
                targetUrl.getText(), source, target,
                authorName.getText(), authorEmail.getText(), Paths.get(workspace.getText().trim()));
    }

    private void checkConnection() {
        try {
            MigrationConfig config = readConfig();
            runAsync("检查连接", () -> {
                CredentialContext sourceCredentials = null;
                CredentialContext targetCredentials = null;
                try {
                    if (config.getSourceMode() == com.gitmov.model.MigrationConfig.SourceMode.LOCAL_MIRROR) {
                        GitResult mirror = new GitCommandRunner().run(java.util.Arrays.asList("--git-dir",
                                config.getSourceMirror().toAbsolutePath().toString(), "rev-parse", "--is-bare-repository"), null, null);
                        if (!mirror.isSuccess() || !"true".equalsIgnoreCase(mirror.getStdout().trim())) {
                            throw new IOException("选择的目录不是 Git bare mirror: " + config.getSourceMirror());
                        }
                    } else {
                        sourceCredentials = new CredentialContext(config.getSourceAuth());
                    }
                    targetCredentials = new CredentialContext(config.getTargetAuth());
                    GitCommandRunner runner = new GitCommandRunner();
                    GitResult version = runner.run(java.util.Collections.singletonList("--version"), null, null);
                    if (!version.isSuccess()) throw new IOException("Git 不可用: " + version.combinedOutput());
                    if (config.getSourceMode() == com.gitmov.model.MigrationConfig.SourceMode.URL) {
                        GitResult source = runner.run(java.util.Arrays.asList("ls-remote", GitUrlParser.normalize(config.getSourceUrl())), null, sourceCredentials);
                        if (!source.isSuccess()) throw new IOException("源仓库连接失败: " + source.combinedOutput());
                    }
                    GitResult target = runner.run(java.util.Arrays.asList("ls-remote", GitUrlParser.normalize(config.getTargetUrl())), null, targetCredentials);
                    if (!target.isSuccess()) throw new IOException("目标仓库连接失败: " + target.combinedOutput());
                    appendLog("连接成功: " + version.getStdout().trim());
                    gitStatus.setText(version.getStdout().trim());
                } finally {
                    if (sourceCredentials != null) sourceCredentials.close();
                    if (targetCredentials != null) targetCredentials.close();
                }
            });
        } catch (Exception e) { showError(e); }
    }

    private void prepare() {
        try {
            final MigrationConfig config = readConfig();
            if (migration != null) migration.close();
            migration = new MigrationService();
            migration.setListener(this);
            runAsync("准备镜像", () -> migration.prepare(config), () -> {
                tableModel.setRows(migration.getRefs().values());
                populateCurrentRefs();
                operationStatus.setText("镜像已准备");
            });
        } catch (Exception e) { showError(e); }
    }

    private void restoreWorkspace() {
        JFileChooser chooser = new JFileChooser(workspace.getText());
        chooser.setDialogTitle("选择之前生成的 run-* 工作空间目录");
        chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;
        final Path runDirectory = chooser.getSelectedFile().toPath().toAbsolutePath().normalize();
        try {
            WorkspaceStateStore.StoredConfig stored;
            try (MigrationService inspector = new MigrationService()) {
                stored = inspector.inspectWorkspace(runDirectory);
            }
            if (stored.getSourceMode() == MigrationConfig.SourceMode.LOCAL_MIRROR) {
                sourceMirrorMode.doClick();
                sourceMirrorPath.setText(stored.getSourceMirror() == null ? "" : stored.getSourceMirror().toString());
            } else {
                sourceUrlMode.doClick();
                sourceUrl.setText(stored.getSourceUrl());
            }
            targetUrl.setText(stored.getTargetUrl());
            if (!stored.getAuthorName().isEmpty()) authorName.setText(stored.getAuthorName());
            if (!stored.getAuthorEmail().isEmpty()) authorEmail.setText(stored.getAuthorEmail());
            if (runDirectory.getParent() != null) workspace.setText(runDirectory.getParent().toString());
            final AuthConfig source = sourceAuth.getOptionalAuthConfig();
            final AuthConfig target = targetAuth.getAuthConfig();
            if (migration != null) migration.close();
            migration = new MigrationService();
            migration.setListener(this);
            runAsync("恢复工作空间", () -> migration.restore(runDirectory, source, target,
                    authorName.getText(), authorEmail.getText()), () -> {
                tableModel.setRows(migration.getRefs().values());
                populateCurrentRefs();
                operationStatus.setText("已恢复: " + runDirectory.getFileName());
            });
        } catch (Exception e) {
            showError(e);
        }
    }

    private void migrate() {
        if (migration == null) { showError(new IllegalStateException("请先准备镜像")); return; }
        runAsync("迁移引用", () -> migration.migrateAll(), () -> operationStatus.setText("迁移完成，可处理失败分支"));
    }

    private void retrySelected() {
        if (migration == null) { showError(new IllegalStateException("请先准备镜像")); return; }
        BranchWorktree selected = selectedRef();
        if (selected == null) return;
        runAsync("重试 " + selected.getRef().getName(), () -> migration.retry(selected));
    }

    private void editSelected() {
        if (migration == null) { showError(new IllegalStateException("请先准备镜像")); return; }
        BranchWorktree selected = selectedRef();
        if (selected == null) {
            showError(new IllegalArgumentException("请选择一个分支或标签")); return;
        }
        runAsync("打开分支工作区", () -> migration.ensureWorktree(selected), () -> {
            new BranchEditorDialog(this, migration, selected, () -> tableModel.fireTableDataChanged()).setVisible(true);
            tableModel.fireTableDataChanged();
        });
    }

    private void populateCurrentRefs() {
        currentRef.removeAllItems();
        String defaultName = migration.getDefaultBranchName();
        BranchWorktree preferred = null;
        BranchWorktree fallback = null;
        for (BranchWorktree ref : migration.listRefs()) {
            if (ref.getRef().getType() != com.gitmov.model.RefInfo.Type.BRANCH) continue;
            currentRef.addItem(ref);
            if (defaultName != null && defaultName.equals(ref.getRef().getName())) preferred = ref;
            if (fallback == null || "main".equals(ref.getRef().getName())
                    || ("master".equals(ref.getRef().getName()) && !"main".equals(fallback.getRef().getName()))) fallback = ref;
        }
        if (preferred == null) preferred = fallback;
        if (preferred != null) currentRef.setSelectedItem(preferred);
    }

    private void viewCommittedFiles() {
        BranchWorktree ref = selectedRef();
        if (ref == null) return;
        List<String> paths = ref.getToolTrackedFiles();
        if (paths.isEmpty()) { JOptionPane.showMessageDialog(this, "该引用没有已提交的工具修改", "已修改文件", JOptionPane.INFORMATION_MESSAGE); return; }
        String path = (String) JOptionPane.showInputDialog(this, "选择文件查看工具修改 Diff:", "已修改文件", JOptionPane.PLAIN_MESSAGE, null, paths.toArray(), paths.get(0));
        if (path == null) return;
        com.gitmov.core.BranchEditorService editor = new com.gitmov.core.BranchEditorService(new GitCommandRunner(), migration);
        JTextArea diff = new JTextArea(editor.diffToolFile(ref, path));
        diff.setEditable(false); diff.setFont(new java.awt.Font("Monospaced", java.awt.Font.PLAIN, 12));
        JScrollPane pane = new JScrollPane(diff); pane.setPreferredSize(new Dimension(900, 550));
        JOptionPane.showMessageDialog(this, pane, ref.getRef().getName() + " / " + path, JOptionPane.INFORMATION_MESSAGE);
    }

    private void mergeSelectedIntoCurrent() { transferChanges(false); }
    private void mergeCurrentIntoSelected() { transferChanges(true); }

    private void transferChanges(boolean currentToSelected) {
        if (migration == null) { showError(new IllegalStateException("请先准备镜像")); return; }
        BranchWorktree selected = selectedRef();
        BranchWorktree current = (BranchWorktree) currentRef.getSelectedItem();
        if (selected == null || current == null) { showError(new IllegalArgumentException("请选择当前分支和另一个引用")); return; }
        BranchWorktree target = currentToSelected ? selected : current;
        BranchWorktree source = currentToSelected ? current : selected;
        if (source == target) { showError(new IllegalArgumentException("来源和目标不能是同一个引用")); return; }
        if (target.getRef().getType() == com.gitmov.model.RefInfo.Type.TAG) {
            int confirm = JOptionPane.showConfirmDialog(this, "目标是标签。合入会修改该标签工作区内容；提交并推送将更新标签目标。继续？", "确认修改标签", JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
            if (confirm != JOptionPane.YES_OPTION) return;
        }
        if (source.getToolCommittedFiles().isEmpty()) { JOptionPane.showMessageDialog(this, "来源引用没有已提交的工具修改", "合入修改", JOptionPane.INFORMATION_MESSAGE); return; }
        final List<MergeItem> mergeItems = new ArrayList<MergeItem>();
        final int[] skipped = {0};
        runAsync("准备文件级合入", () -> {
            migration.ensureWorktree(source);
            migration.ensureWorktree(target);
            com.gitmov.core.BranchEditorService service = new com.gitmov.core.BranchEditorService(new GitCommandRunner(), migration);
            List<com.gitmov.core.BranchEditorService.MergePreview> previews = service.previewMergeFiles(
                    target, source, source.getToolCommittedFiles());
            for (com.gitmov.core.BranchEditorService.MergePreview preview : previews) {
                mergeItems.add(new MergeItem(preview, preview.getMergedContent()));
            }
            skipped[0] = Math.max(0, source.getToolCommittedFiles().size() - previews.size());
            appendLog("批量预览完成：" + previews.size() + " 个文件待应用，跳过 " + skipped[0]
                    + " 个；目标与基线相同的文件已使用 Blob 快速路径");
        }, () -> {
            List<MergeItem> conflicts = new ArrayList<MergeItem>();
            List<MergeItem> deleteConflicts = new ArrayList<MergeItem>();
            for (MergeItem item : mergeItems) {
                if (!item.preview.hasConflict()) continue;
                if (item.preview.isDeletion()) {
                    item.apply = false;
                    deleteConflicts.add(item);
                } else conflicts.add(item);
            }
            if (!deleteConflicts.isEmpty() && !showDeletionConflictWorkbench(deleteConflicts)) {
                appendLog("删除冲突处理已取消，未写入目标工作区");
                return;
            }
            if (!conflicts.isEmpty() && !showMergeWorkbench(conflicts)) {
                appendLog("文件级合入已取消，未写入目标工作区");
                return;
            }
            int notApplied = skipped[0];
            List<com.gitmov.core.BranchEditorService.MergePreview> applyPreviews = new ArrayList<com.gitmov.core.BranchEditorService.MergePreview>();
            List<String> applyContents = new ArrayList<String>();
            for (MergeItem item : mergeItems) {
                if (!item.apply) {
                    appendLog("按用户选择保留目标文件 " + item.preview.getPath());
                    notApplied++;
                    continue;
                }
                if (!item.preview.isDeletion() && hasConflictMarkers(item.content)) {
                    appendLog("冲突仍有未解决标记，跳过 " + item.preview.getPath());
                    notApplied++;
                    continue;
                }
                applyPreviews.add(item.preview);
                applyContents.add(item.content);
            }
            final int skippedCount = notApplied;
            final int applyCount = applyPreviews.size();
            if (applyCount == 0) {
                JOptionPane.showMessageDialog(this, "文件级合入完成：写入 0 个文件，跳过 " + skippedCount + " 个。",
                        "合入修改", JOptionPane.INFORMATION_MESSAGE);
                return;
            }
            runAsync("应用文件级修改（" + applyCount + " 个文件）", () -> {
                com.gitmov.core.BranchEditorService service = new com.gitmov.core.BranchEditorService(new GitCommandRunner(), migration);
                service.applyMergeBatch(target, applyPreviews, applyContents);
            }, () -> {
                tableModel.fireTableDataChanged();
                JOptionPane.showMessageDialog(this, "文件级合入完成：写入 " + applyCount + " 个文件，跳过 " + skippedCount
                        + " 个。\n目标仅标记为待提交，请检查 Diff 后再提交。", "合入修改", JOptionPane.INFORMATION_MESSAGE);
            });
        });
    }

    private boolean showDeletionConflictWorkbench(List<MergeItem> conflicts) {
        final JDialog dialog = new JDialog(this, "批量解决删除冲突（" + conflicts.size() + " 个文件）",
                JDialog.ModalityType.APPLICATION_MODAL);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        dialog.setLayout(new BorderLayout(6, 6));
        DefaultListModel<MergeItem> model = new DefaultListModel<MergeItem>();
        for (MergeItem item : conflicts) model.addElement(item);
        JList<MergeItem> files = new JList<MergeItem>(model);
        files.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        files.setBorder(BorderFactory.createEmptyBorder(4, 4, 4, 4));
        dialog.add(new JScrollPane(files), BorderLayout.CENTER);
        JLabel explanation = new JLabel("这些目标文件已不同于源修改前版本。逐项选择删除或保留；默认保留。", JLabel.LEFT);
        JPanel top = new JPanel(new BorderLayout());
        top.setBorder(BorderFactory.createEmptyBorder(8, 8, 0, 8));
        top.add(explanation, BorderLayout.CENTER);
        dialog.add(top, BorderLayout.NORTH);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton delete = new JButton("删除目标文件");
        JButton keep = new JButton("保留目标文件");
        JButton cancel = new JButton("取消全部");
        JButton confirm = new JButton("确认处理");
        buttons.add(delete); buttons.add(keep); buttons.add(cancel); buttons.add(confirm);
        dialog.add(buttons, BorderLayout.SOUTH);
        Runnable refresh = () -> {
            files.repaint();
            MergeItem item = files.getSelectedValue();
            if (item != null) explanation.setText((item.apply ? "将删除: " : "将保留: ") + item.preview.getPath());
        };
        delete.addActionListener(e -> { MergeItem item = files.getSelectedValue(); if (item != null) { item.apply = true; refresh.run(); } });
        keep.addActionListener(e -> { MergeItem item = files.getSelectedValue(); if (item != null) { item.apply = false; refresh.run(); } });
        files.addListSelectionListener(e -> { if (!e.getValueIsAdjusting()) refresh.run(); });
        final boolean[] approved = {false};
        cancel.addActionListener(e -> dialog.dispose());
        confirm.addActionListener(e -> { approved[0] = true; dialog.dispose(); });
        dialog.getRootPane().setDefaultButton(confirm);
        files.setSelectedIndex(0);
        dialog.setSize(new Dimension(760, 500));
        dialog.setLocationRelativeTo(this);
        dialog.setVisible(true);
        return approved[0];
    }

    private boolean showMergeWorkbench(List<MergeItem> conflicts) {
        final JDialog dialog = new JDialog(this, "批量解决文件冲突（" + conflicts.size() + " 个文件）", JDialog.ModalityType.APPLICATION_MODAL);
        dialog.setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        dialog.setLayout(new BorderLayout(6, 6));
        DefaultListModel<MergeItem> files = new DefaultListModel<MergeItem>();
        for (MergeItem item : conflicts) files.addElement(item);
        JList<MergeItem> fileList = new JList<MergeItem>(files);
        fileList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        JScrollPane fileScroll = new JScrollPane(fileList);
        fileScroll.setBorder(BorderFactory.createTitledBorder("冲突文件"));
        fileScroll.setPreferredSize(new Dimension(260, 500));

        JTabbedPane versions = new JTabbedPane();
        JTextArea base = conflictArea();
        JTextArea target = conflictArea();
        JTextArea tool = conflictArea();
        JTextArea result = conflictArea();
        result.setEditable(true);
        versions.addTab("基准版本", conflictPane(base));
        versions.addTab("目标分支", conflictPane(target));
        versions.addTab("工具修改", conflictPane(tool));
        versions.addTab("最终内容（编辑）", conflictPane(result));

        JPanel content = new JPanel(new BorderLayout(4, 4));
        JLabel selectedPath = new JLabel(" ");
        content.add(selectedPath, BorderLayout.NORTH);
        content.add(versions, BorderLayout.CENTER);
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, fileScroll, content);
        split.setResizeWeight(0.22);
        split.setContinuousLayout(true);
        dialog.add(split, BorderLayout.CENTER);

        JLabel status = new JLabel("修改最终内容页签中的冲突标记；可切换文件，所有结果会在确认后一起写入。取消则不写入任何文件。");
        JPanel footer = new JPanel(new BorderLayout(6, 6));
        footer.setBorder(BorderFactory.createEmptyBorder(0, 8, 8, 8));
        footer.add(status, BorderLayout.CENTER);
        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        JButton previous = new JButton("上一个文件");
        JButton next = new JButton("下一个文件");
        JButton cancel = new JButton("取消");
        JButton apply = new JButton("确认全部解决");
        buttons.add(previous); buttons.add(next); buttons.add(cancel); buttons.add(apply);
        footer.add(buttons, BorderLayout.SOUTH);
        dialog.add(footer, BorderLayout.SOUTH);

        final MergeItem[] displayed = {null};
        Runnable loadSelected = () -> {
            MergeItem item = fileList.getSelectedValue();
            if (item == null) return;
            if (displayed[0] != null) displayed[0].content = result.getText();
            displayed[0] = item;
            selectedPath.setText(item.preview.getPath());
            base.setText(item.preview.getBase());
            target.setText(item.preview.getTargetContent());
            tool.setText(item.preview.getSourceContent());
            result.setText(item.content);
            result.setCaretPosition(0);
            base.setCaretPosition(0); target.setCaretPosition(0); tool.setCaretPosition(0);
            status.setText("文件 " + (fileList.getSelectedIndex() + 1) + " / " + conflicts.size());
        };
        fileList.addListSelectionListener(e -> { if (!e.getValueIsAdjusting()) loadSelected.run(); });
        previous.addActionListener(e -> fileList.setSelectedIndex(Math.max(0, fileList.getSelectedIndex() - 1)));
        next.addActionListener(e -> fileList.setSelectedIndex(Math.min(files.size() - 1, fileList.getSelectedIndex() + 1)));
        cancel.addActionListener(e -> dialog.dispose());
        final boolean[] approved = {false};
        apply.addActionListener(e -> {
            if (displayed[0] != null) displayed[0].content = result.getText();
            for (MergeItem item : conflicts) {
                if (hasConflictMarkers(item.content)) {
                    fileList.setSelectedValue(item, true);
                    versions.setSelectedIndex(3);
                    status.setText("仍有冲突标记，请先解决文件: " + item.preview.getPath());
                    JOptionPane.showMessageDialog(dialog, "最终内容仍包含 Git 冲突标记。请修改后再确认。", "冲突未解决", JOptionPane.WARNING_MESSAGE);
                    return;
                }
            }
            approved[0] = true;
            dialog.dispose();
        });
        dialog.getRootPane().setDefaultButton(apply);
        fileList.setSelectedIndex(0);
        Dimension screen = Toolkit.getDefaultToolkit().getScreenSize();
        dialog.setSize(Math.min(1400, screen.width - 80), Math.min(950, screen.height - 100));
        dialog.setMinimumSize(new Dimension(Math.min(850, screen.width - 40), Math.min(600, screen.height - 60)));
        dialog.setLocationRelativeTo(this);
        dialog.setVisible(true);
        if (displayed[0] != null) displayed[0].content = result.getText();
        return approved[0];
    }

    private JTextArea conflictArea() {
        JTextArea area = new JTextArea();
        area.setFont(new java.awt.Font("Monospaced", java.awt.Font.PLAIN, 13));
        area.setLineWrap(false);
        area.setTabSize(4);
        return area;
    }

    private JScrollPane conflictPane(JTextArea area) {
        JScrollPane pane = new JScrollPane(area, JScrollPane.VERTICAL_SCROLLBAR_ALWAYS, JScrollPane.HORIZONTAL_SCROLLBAR_AS_NEEDED);
        pane.setWheelScrollingEnabled(true);
        return pane;
    }

    private static final class MergeItem {
        private final com.gitmov.core.BranchEditorService.MergePreview preview;
        private String content;
        private boolean apply = true;
        private MergeItem(com.gitmov.core.BranchEditorService.MergePreview preview, String content) {
            this.preview = preview;
            this.content = content == null ? "" : content;
        }
        @Override public String toString() {
            return preview.isDeletion() && preview.hasConflict()
                    ? (apply ? "[删除] " : "[保留] ") + preview.getPath() : preview.getPath();
        }
    }
    private boolean hasConflictMarkers(String content) {
        if (content == null) return false;
        for (String line : content.split("\r?\n")) {
            if (line.startsWith("<<<<<<< ") || line.startsWith("=======") || line.startsWith(">>>>>>> ")) return true;
        }
        return false;
    }

    private BranchWorktree selectedRef() {
        int view = table.getSelectedRow();
        if (view < 0) { showError(new IllegalArgumentException("请先选择分支或标签")); return null; }
        int model = table.convertRowIndexToModel(view);
        return tableModel.getRow(model);
    }

    private void exportReport() {
        if (migration == null) { showError(new IllegalStateException("暂无迁移报告")); return; }
        JFileChooser chooser = new JFileChooser();
        chooser.setSelectedFile(new java.io.File("gitmov-report.txt"));
        if (chooser.showSaveDialog(this) != JFileChooser.APPROVE_OPTION) return;
        try {
            List<String> lines = new ArrayList<String>(migration.getReport().getEvents());
            lines.add("");
            for (BranchWorktree ref : migration.getRefs().values()) {
                lines.add(ref.getRef().getType() + "\t" + ref.getRef().getName() + "\t" + ref.getStatus() + "\t" + ref.getMessage());
                if (ref.getRejection() != null) lines.add(ref.getRejection().getRawMessage());
            }
            Files.write(chooser.getSelectedFile().toPath(), lines, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            appendLog("报告已导出: " + chooser.getSelectedFile());
        } catch (IOException e) { showError(e); }
    }

    private void clearLog() {
        log.setText("");
        if (migration != null) migration.clearReportEvents();
    }

    private void cleanupWorkspace() {
        if (migration == null || migration.getRunRoot() == null) return;
        int result = JOptionPane.showConfirmDialog(this, "确认删除本次镜像、工作区和备份?", "清理工作区", JOptionPane.YES_NO_OPTION);
        if (result != JOptionPane.YES_OPTION) return;
        try {
            deleteTree(migration.getRunRoot());
            appendLog("工作区已清理");
        } catch (IOException e) { showError(e); }
    }

    private void deleteTree(Path path) throws IOException {
        if (Files.isDirectory(path)) {
            try (java.nio.file.DirectoryStream<Path> stream = Files.newDirectoryStream(path)) {
                for (Path child : stream) deleteTree(child);
            }
        }
        Files.deleteIfExists(path);
    }

    private void runAsync(String description, final ThrowingAction action) {
        runAsync(description, action, null);
    }

    private void runAsync(String description, final ThrowingAction action, final Runnable done) {
        if (busy) { showError(new IllegalStateException("已有操作正在运行")); return; }
        busy = true;
        operationStatus.setText(description + "...");
        new SwingWorker<Void, Void>() {
            private Exception failure;
            @Override protected Void doInBackground() {
                try { action.run(); } catch (Exception e) { failure = e; }
                return null;
            }
            @Override protected void done() {
                busy = false;
                if (failure != null) showError(failure);
                else if (done != null) done.run();
                tableModel.fireTableDataChanged();
            }
        }.execute();
    }

    private void appendLog(String message) {
        Runnable action = () -> {
            log.append(message + System.lineSeparator());
            log.setCaretPosition(log.getDocument().getLength());
        };
        if (javax.swing.SwingUtilities.isEventDispatchThread()) action.run(); else javax.swing.SwingUtilities.invokeLater(action);
    }

    private void showError(Exception e) {
        appendLog("错误: " + e.getMessage());
        JOptionPane.showMessageDialog(this, e.getMessage(), "操作失败", JOptionPane.ERROR_MESSAGE);
        operationStatus.setText("失败");
    }

    @Override public void onLog(String message) { appendLog(message); }
    @Override public void onRefUpdated(BranchWorktree ref) {
        javax.swing.SwingUtilities.invokeLater(() -> {
            tableModel.refresh(ref);
            appendLog(ref.getRef().getName() + " -> " + ref.getStatus());
            if (ref.getRejection() != null) {
                appendLog("规则拒绝返回:\n" + ref.getRejection().getRawMessage());
                if (!ref.getRejection().getCandidatePaths().isEmpty()) {
                    appendLog("可能相关路径: " + ref.getRejection().getCandidatePaths());
                }
            }
        });
    }
    @Override public void onError(String message, Throwable error) { appendLog(message + (error == null ? "" : ": " + error.getMessage())); }

    private interface ThrowingAction { void run() throws Exception; }
}
