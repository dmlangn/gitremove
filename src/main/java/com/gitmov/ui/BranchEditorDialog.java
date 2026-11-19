package com.gitmov.ui;

import com.gitmov.core.BranchEditorService;
import com.gitmov.core.MigrationService;
import com.gitmov.model.BranchWorktree;

import javax.swing.BorderFactory;
import javax.swing.DefaultComboBoxModel;
import javax.swing.JButton;
import javax.swing.JCheckBox;
import javax.swing.JComboBox;
import javax.swing.JDialog;
import javax.swing.JFileChooser;
import javax.swing.JFrame;
import javax.swing.JList;
import javax.swing.JLabel;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JProgressBar;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.JTextPane;
import javax.swing.JTree;
import javax.swing.DefaultListModel;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.border.EmptyBorder;
import javax.swing.event.TreeSelectionEvent;
import javax.swing.tree.DefaultMutableTreeNode;
import javax.swing.tree.DefaultTreeModel;
import javax.swing.tree.DefaultTreeCellRenderer;
import javax.swing.tree.TreePath;
import java.awt.BorderLayout;
import java.awt.FlowLayout;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.Window;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Locale;
import java.util.List;

public final class BranchEditorDialog extends JDialog {
    private final MigrationService migration;
    private final BranchWorktree branch;
    private final BranchEditorService editor;
    private final Runnable changed;
    private final JTree tree = new JTree();
    private final JTextArea text = new JTextArea();
    private final JTextArea info = new JTextArea();
    private final JButton refreshButton = new JButton("刷新文件树");
    private final JButton deleteButton = new JButton("删除选中路径");
    private final JButton saveButton = new JButton("保存文件");
    private final JButton diffButton = new JButton("查看 Diff");
    private final JComboBox<String> charset = new JComboBox<String>();
    private final JCheckBox bom = new JCheckBox("UTF-8 BOM");
    private final JTextField searchField = new JTextField(28);
    private final JTextField fileFilterField = new JTextField(com.gitmov.core.SearchRules.DEFAULT, 24);
    private final JTextField findInFileField = new JTextField(18);
    private final JComboBox<String> searchMode = new JComboBox<String>(new String[]{"文件名/路径", "文件内容"});
    private final JButton searchButton = new JButton("搜索");
    private final JLabel searchStatus = new JLabel();
    private final DefaultListModel<SearchHit> searchModel = new DefaultListModel<SearchHit>();
    private final JList<SearchHit> searchResults = new JList<SearchHit>(searchModel);
    private final JButton commitButton = new JButton("提交并准备重试");
    private final JButton cancelCommitButton = new JButton("取消提交");
    private final JProgressBar commitProgress = new JProgressBar();
    private final JLabel commitStatus = new JLabel("就绪");
    private volatile Thread commitThread;
    private volatile boolean commitCancellable;
    private volatile boolean commitCancellationRequested;
    private Path selected;
    private BranchEditorService.TextDocument document;
    private boolean treeInitialized;

    public BranchEditorDialog(Window owner, MigrationService migration, BranchWorktree branch) {
        this(owner, migration, branch, null);
    }

    public BranchEditorDialog(Window owner, MigrationService migration, BranchWorktree branch, Runnable changed) {
        super(owner, "编辑引用: " + branch.getRef().getName(), ModalityType.MODELESS);
        this.migration = migration;
        this.branch = branch;
        this.changed = changed;
        this.editor = new BranchEditorService(new com.gitmov.core.GitCommandRunner(), migration);
        setDefaultCloseOperation(JDialog.DISPOSE_ON_CLOSE);
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosing(WindowEvent event) {
                requestCommitCancellation();
            }
        });
        setSize(1050, 700);
        setLocationRelativeTo(owner);
        buildUi();
        refreshTree();
    }

    private void buildUi() {
        JPanel root = new JPanel(new BorderLayout(6, 6));
        root.setBorder(new EmptyBorder(8, 8, 8, 8));
        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT));
        JButton refresh = refreshButton;
        JButton delete = deleteButton;
        JButton save = saveButton;
        JButton diff = diffButton;
        JButton commit = commitButton;
        top.add(refresh); top.add(delete); top.add(save); top.add(diff); top.add(commit);
        top.add(new JLabel("编码:"));
        charset.setModel(new DefaultComboBoxModel<String>(new String[]{"UTF-8", "GB18030", "ISO-8859-1"}));
        top.add(charset); top.add(bom);
        JPanel search = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        search.add(new JLabel("搜索"));
        search.add(searchMode);
        search.add(searchField);
        search.add(searchButton);
        search.add(searchStatus);
        search.add(new JLabel("文件规则:"));
        search.add(fileFilterField);
        JPanel north = new JPanel(new BorderLayout());
        north.add(top, BorderLayout.NORTH);
        north.add(search, BorderLayout.SOUTH);
        root.add(north, BorderLayout.NORTH);

        tree.setRootVisible(true);
        tree.setShowsRootHandles(true);
        tree.setCellRenderer(new PathTreeCellRenderer());
        JScrollPane treeScroll = new JScrollPane(tree);
        treeScroll.setBorder(BorderFactory.createTitledBorder("文件树"));
        searchResults.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        searchResults.setVisibleRowCount(5);
        JScrollPane searchScroll = new JScrollPane(searchResults);
        searchScroll.setBorder(BorderFactory.createTitledBorder("搜索结果（双击或选择定位）"));
        JSplitPane left = new JSplitPane(JSplitPane.VERTICAL_SPLIT, treeScroll, searchScroll);
        left.setResizeWeight(0.78);
        text.setFont(new java.awt.Font(Font.MONOSPACED, Font.PLAIN, 13));
        text.setLineWrap(false);
        JScrollPane textScroll = new JScrollPane(text);
        textScroll.setRowHeaderView(new LineNumberView(text));
        textScroll.setBorder(BorderFactory.createTitledBorder("文件内容"));
        JPanel textPanel = new JPanel(new BorderLayout(3, 3));
        textPanel.add(textScroll, BorderLayout.CENTER);
        JPanel findInFile = new JPanel(new FlowLayout(FlowLayout.LEFT, 4, 2));
        JButton findNext = new JButton("查找下一个");
        findInFile.add(new JLabel("文件内查找:")); findInFile.add(findInFileField); findInFile.add(findNext);
        textPanel.add(findInFile, BorderLayout.SOUTH);
        info.setEditable(false);
        info.setLineWrap(true);
        info.setWrapStyleWord(true);
        JScrollPane infoScroll = new JScrollPane(info);
        infoScroll.setBorder(BorderFactory.createTitledBorder("状态"));
        JSplitPane right = new JSplitPane(JSplitPane.VERTICAL_SPLIT, textPanel, infoScroll);
        right.setResizeWeight(0.8);
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
        split.setResizeWeight(0.3);
        root.add(split, BorderLayout.CENTER);
        JPanel commitPanel = new JPanel(new BorderLayout(6, 2));
        commitProgress.setStringPainted(true);
        commitProgress.setString("");
        cancelCommitButton.setEnabled(false);
        commitPanel.add(commitStatus, BorderLayout.CENTER);
        commitPanel.add(commitProgress, BorderLayout.SOUTH);
        commitPanel.add(cancelCommitButton, BorderLayout.EAST);
        root.add(commitPanel, BorderLayout.SOUTH);

        refresh.addActionListener(e -> refreshTree());
        delete.addActionListener(e -> deleteSelected());
        save.addActionListener(e -> saveSelected());
        diff.addActionListener(e -> showDiff());
        commit.addActionListener(e -> commitBranch());
        cancelCommitButton.addActionListener(e -> requestCommitCancellation());
        searchButton.addActionListener(e -> search());
        searchField.addActionListener(e -> search());
        findNext.addActionListener(e -> findNextInFile());
        findInFileField.addActionListener(e -> findNextInFile());
        searchResults.addListSelectionListener(e -> {
            if (!e.getValueIsAdjusting()) locateHit(searchResults.getSelectedValue());
        });
        tree.addTreeSelectionListener(this::selectionChanged);
        setContentPane(root);
    }

    private void refreshTree() {
        try {
            TreeExpansionState expansion = captureExpansionState();
            DefaultMutableTreeNode root = node(branch.getPath(), true);
            tree.setModel(new DefaultTreeModel(root));
            if (!treeInitialized) {
                expandRoot();
                treeInitialized = true;
            } else {
                restoreExpansionState(expansion);
            }
            info.setText("工作区: " + branch.getPath() + "\n状态: " + branch.getStatus());
        } catch (Exception e) {
            info.setText("读取文件树失败: " + e.getMessage());
        }
    }

    private DefaultMutableTreeNode node(Path path, boolean root) throws Exception {
        DefaultMutableTreeNode node = new DefaultMutableTreeNode(path);
        if (Files.isDirectory(path, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            for (Path child : editor.listChildren(path)) {
                if (".git".equals(child.getFileName().toString())) continue;
                node.add(node(child, false));
            }
        }
        return node;
    }

    private void expandRoot() {
        if (tree.getRowCount() > 0) tree.expandRow(0);
    }

    private TreeExpansionState captureExpansionState() {
        java.util.Set<Path> expanded = new java.util.HashSet<Path>();
        for (int row = 0; row < tree.getRowCount(); row++) {
            TreePath path = tree.getPathForRow(row);
            if (path != null && tree.isExpanded(path)) {
                Object last = ((DefaultMutableTreeNode) path.getLastPathComponent()).getUserObject();
                if (last instanceof Path) expanded.add((Path) last);
            }
        }
        return new TreeExpansionState(expanded, selected);
    }

    private void restoreExpansionState(TreeExpansionState state) {
        DefaultMutableTreeNode root = (DefaultMutableTreeNode) tree.getModel().getRoot();
        restoreExpandedNodes(root, state.expandedPaths);
        if (state.selectedPath != null) {
            DefaultMutableTreeNode selectedNode = findNode(root, state.selectedPath);
            if (selectedNode != null) tree.setSelectionPath(new TreePath(selectedNode.getPath()));
        }
    }

    private void restoreExpandedNodes(DefaultMutableTreeNode node, java.util.Set<Path> expanded) {
        Object user = node.getUserObject();
        if (user instanceof Path && expanded.contains(user)) tree.expandPath(new TreePath(node.getPath()));
        for (int i = 0; i < node.getChildCount(); i++) {
            restoreExpandedNodes((DefaultMutableTreeNode) node.getChildAt(i), expanded);
        }
    }

    private void selectionChanged(TreeSelectionEvent event) {
        Object value = event.getPath().getLastPathComponent();
        if (!(value instanceof DefaultMutableTreeNode)) return;
        Object user = ((DefaultMutableTreeNode) value).getUserObject();
        if (!(user instanceof Path)) return;
        selected = (Path) user;
        loadSelectedFile();
    }

    private void loadSelectedFile() {
        if (!Files.isRegularFile(selected)) {
            text.setText("");
            info.setText("目录: " + selected);
            return;
        }
        try {
            if (!editor.isText(selected)) {
                text.setText("");
                info.setText("二进制或超大文件，只支持删除，不直接编辑: " + selected);
                return;
            }
            document = editor.readText(selected, selectedCharset());
            text.setText(document.getContent());
            bom.setSelected(document.hasBom());
            info.setText("文件: " + branch.getPath().relativize(selected) + "\n编码: " + document.getCharset());
        } catch (Exception e) {
            info.setText("读取文件失败: " + e.getMessage());
        }
    }

    private void search() {
        final String query = searchField.getText().trim();
        if (query.isEmpty()) {
            searchStatus.setText("请输入搜索内容");
            return;
        }
        searchButton.setEnabled(false);
        searchStatus.setText("搜索中...");
        final boolean contentMode = "文件内容".equals(searchMode.getSelectedItem());
        final String fileRules = fileFilterField.getText();
        new javax.swing.SwingWorker<List<SearchHit>, Void>() {
            private Exception failure;

            @Override protected List<SearchHit> doInBackground() {
                try {
                    return contentMode ? searchContent(query, fileRules) : searchNames(query);
                } catch (Exception e) {
                    failure = e;
                    return new ArrayList<SearchHit>();
                }
            }

            @Override protected void done() {
                searchButton.setEnabled(true);
                searchModel.clear();
                if (failure != null) {
                    searchStatus.setText("搜索失败: " + failure.getMessage());
                    return;
                }
                try {
                    for (SearchHit hit : get()) searchModel.addElement(hit);
                    searchStatus.setText("找到 " + searchModel.size() + " 个结果");
                } catch (Exception e) {
                    searchStatus.setText("搜索失败: " + e.getMessage());
                }
            }
        }.execute();
    }

    private List<SearchHit> searchNames(String query) throws java.io.IOException {
        final String lowerQuery = query.toLowerCase(Locale.ROOT);
        List<SearchHit> hits = new ArrayList<SearchHit>();
        try (java.util.stream.Stream<Path> stream = Files.walk(branch.getPath())) {
            java.util.Iterator<Path> iterator = stream.iterator();
            while (iterator.hasNext() && hits.size() < 500) {
                Path path = iterator.next();
                if (isGitMetadata(path) || Files.isSymbolicLink(path)) continue;
                String relative = relativePath(path);
                String name = path.getFileName() == null ? relative : path.getFileName().toString();
                if (name.toLowerCase(Locale.ROOT).contains(lowerQuery)
                        || relative.toLowerCase(Locale.ROOT).contains(lowerQuery)) {
                    hits.add(new SearchHit(path, -1, -1, null, relative));
                }
            }
        }
        return hits;
    }

    private List<SearchHit> searchContent(String query, String fileRules) throws java.io.IOException {
        final String lowerQuery = query.toLowerCase(Locale.ROOT);
        List<SearchHit> hits = new ArrayList<SearchHit>();
        try (java.util.stream.Stream<Path> stream = Files.walk(branch.getPath())) {
            java.util.Iterator<Path> iterator = stream.iterator();
            while (iterator.hasNext() && hits.size() < 500) {
                Path path = iterator.next();
                if (Files.isSymbolicLink(path) || !Files.isRegularFile(path, java.nio.file.LinkOption.NOFOLLOW_LINKS) || isGitMetadata(path) || !editor.isText(path)
                        || !com.gitmov.core.SearchRules.matches(relativePath(path), fileRules)) continue;
                List<SearchHit> fileHits = findContentHits(path, lowerQuery);
                for (SearchHit hit : fileHits) {
                    if (hits.size() >= 500) break;
                    hits.add(hit);
                }
            }
        }
        return hits;
    }

    private List<SearchHit> findContentHits(Path path, String lowerQuery) throws java.io.IOException {
        List<SearchHit> result = new ArrayList<SearchHit>();
        List<Charset> charsets = Arrays.asList(StandardCharsets.UTF_8,
                Charset.forName("GB18030"), StandardCharsets.ISO_8859_1);
        for (Charset candidate : charsets) {
            BranchEditorService.TextDocument document = editor.readText(path, candidate);
            String content = document.getContent();
            String lowerContent = content.toLowerCase(Locale.ROOT);
            int index = lowerContent.indexOf(lowerQuery);
            while (index >= 0 && result.size() < 100) {
                int line = 1;
                int lineStart = 0;
                for (int i = 0; i < index; i++) {
                    if (content.charAt(i) == '\n') {
                        line++;
                        lineStart = i + 1;
                    }
                }
                int end = content.indexOf('\n', index);
                if (end < 0) end = content.length();
                String snippet = content.substring(lineStart, end).trim();
                if (snippet.length() > 160) snippet = snippet.substring(0, 160) + "...";
                result.add(new SearchHit(path, line, index - lineStart + 1, candidate,
                        relativePath(path) + "  " + snippet));
                index = lowerContent.indexOf(lowerQuery, index + Math.max(1, lowerQuery.length()));
            }
            if (!result.isEmpty()) return result;
        }
        return result;
    }

    private void locateHit(SearchHit hit) {
        if (hit == null) return;
        if (hit.charset != null) charset.setSelectedItem(hit.charset.name());
        DefaultMutableTreeNode root = (DefaultMutableTreeNode) tree.getModel().getRoot();
        DefaultMutableTreeNode found = findNode(root, hit.path);
        if (found != null) {
            TreePath treePath = new TreePath(found.getPath());
            if (treePath.getParentPath() != null) tree.expandPath(treePath.getParentPath());
            tree.setSelectionPath(treePath);
            tree.scrollPathToVisible(treePath);
        } else {
            selected = hit.path;
            loadSelectedFile();
        }
        if (hit.line > 0) {
            SwingUtilities.invokeLater(() -> moveCaret(hit.line, hit.column));
        }
    }

    private void moveCaret(int line, int column) {
        String content = text.getText();
        int currentLine = 1;
        int offset = 0;
        while (currentLine < line && offset < content.length()) {
            if (content.charAt(offset++) == '\n') currentLine++;
        }
        offset = Math.min(content.length(), offset + Math.max(0, column - 1));
        text.requestFocusInWindow();
        text.setCaretPosition(offset);
        text.select(offset, Math.min(content.length(), offset + Math.max(1, searchField.getText().length())));
    }

    private void findNextInFile() {
        String query = findInFileField.getText();
        if (query.isEmpty()) return;
        String content = text.getText();
        int start = Math.max(text.getCaretPosition(), text.getSelectionEnd());
        int found = content.indexOf(query, start);
        if (found < 0) found = content.indexOf(query);
        if (found < 0) { searchStatus.setText("当前文件未找到: " + query); return; }
        text.requestFocusInWindow();
        text.select(found, found + query.length());
        try {
            int line = text.getLineOfOffset(found);
            text.scrollRectToVisible(text.modelToView(found));
            searchStatus.setText("文件内位置: " + (line + 1));
        } catch (Exception ignored) { }
    }

    private DefaultMutableTreeNode findNode(DefaultMutableTreeNode node, Path path) {
        Object value = node.getUserObject();
        if (value instanceof Path && value.equals(path)) return node;
        for (int i = 0; i < node.getChildCount(); i++) {
            DefaultMutableTreeNode found = findNode((DefaultMutableTreeNode) node.getChildAt(i), path);
            if (found != null) return found;
        }
        return null;
    }

    private boolean isGitMetadata(Path path) {
        Path relative = branch.getPath().relativize(path);
        return relative.getNameCount() > 0 && ".git".equals(relative.getName(0).toString());
    }

    private String relativePath(Path path) {
        return branch.getPath().relativize(path).toString().replace('\\', '/');
    }

    private void removeSearchHits(Path deletedPath) {
        for (int i = searchModel.size() - 1; i >= 0; i--) {
            Path hit = searchModel.get(i).path;
            if (hit.equals(deletedPath) || hit.startsWith(deletedPath)) searchModel.remove(i);
        }
    }

    private static final class TreeExpansionState {
        private final java.util.Set<Path> expandedPaths;
        private final Path selectedPath;
        private TreeExpansionState(java.util.Set<Path> expandedPaths, Path selectedPath) {
            this.expandedPaths = expandedPaths;
            this.selectedPath = selectedPath;
        }
    }

    private static final class SearchHit {
        private final Path path;
        private final int line;
        private final int column;
        private final Charset charset;
        private final String display;

        private SearchHit(Path path, int line, int column, Charset charset, String display) {
            this.path = path;
            this.line = line;
            this.column = column;
            this.charset = charset;
            this.display = display;
        }

        @Override public String toString() {
            return line > 0 ? display + " [" + line + ":" + column + "]" : display;
        }
    }

    private void saveSelected() {
        if (selected == null || !Files.isRegularFile(selected)) {
            JOptionPane.showMessageDialog(this, "请选择文本文件", "提示", JOptionPane.INFORMATION_MESSAGE);
            return;
        }
        try {
            editor.saveText(branch, selected, text.getText(), selectedCharset(), bom.isSelected());
            info.setText("已保存，提交前可查看 Diff。状态: " + branch.getStatus());
            notifyChanged();
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, e.getMessage(), "保存失败", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void deleteSelected() {
        if (selected == null || selected.equals(branch.getPath())) return;
        int result = JOptionPane.showConfirmDialog(this, "确认删除:\n" + selected, "确认删除", JOptionPane.YES_NO_OPTION);
        if (result != JOptionPane.YES_OPTION) return;
        try {
            Path deletedPath = selected;
            TreePath selectedTreePath = tree.getSelectionPath();
            DefaultMutableTreeNode selectedNode = selectedTreePath == null ? null
                    : (DefaultMutableTreeNode) selectedTreePath.getLastPathComponent();
            DefaultMutableTreeNode parent = selectedNode == null ? null
                    : (DefaultMutableTreeNode) selectedNode.getParent();
            editor.delete(branch, deletedPath);
            if (selectedNode != null && parent != null) {
                ((DefaultTreeModel) tree.getModel()).removeNodeFromParent(selectedNode);
                tree.clearSelection();
                TreePath parentPath = new TreePath(parent.getPath());
                if (tree.isExpanded(parentPath)) tree.expandPath(parentPath);
            }
            removeSearchHits(deletedPath);
            selected = null;
            text.setText("");
            info.setText("已删除: " + branch.getPath().relativize(deletedPath)
                    + "\n其他目录展开状态保持不变。状态: " + branch.getStatus());
            notifyChanged();
        } catch (Exception e) {
            JOptionPane.showMessageDialog(this, e.getMessage(), "删除失败", JOptionPane.ERROR_MESSAGE);
        }
    }

    private void showDiff() {
        JTextArea area = new JTextArea(editor.diff(branch));
        area.setEditable(false);
        area.setFont(new java.awt.Font(Font.MONOSPACED, Font.PLAIN, 12));
        JScrollPane pane = new JScrollPane(area);
        pane.setPreferredSize(new java.awt.Dimension(900, 500));
        JOptionPane.showMessageDialog(this, pane, "Git Diff", JOptionPane.INFORMATION_MESSAGE);
    }

    private void commitBranch() {
        String message = JOptionPane.showInputDialog(this, "提交信息:", "gitmov: 清理 " + branch.getRef().getName());
        if (message == null) return;
        if (commitThread != null && commitThread.isAlive()) return;
        setCommitBusy(true);
        commitStatus.setText("准备提交...");
        commitProgress.setIndeterminate(true);
        commitProgress.setString("准备中");
        commitCancellable = true;
        commitCancellationRequested = false;
        Thread worker = new Thread(() -> {
            Exception failure = null;
            try {
                editor.commit(branch, message, migration.getConfig().getAuthorName(),
                        migration.getConfig().getAuthorEmail(), (detail, completed, total, cancellable) -> {
                            commitCancellable = cancellable;
                            SwingUtilities.invokeLater(() -> updateCommitProgress(detail, completed, total, cancellable));
                        });
            } catch (Exception e) {
                failure = e;
            }
            final Exception result = failure;
            SwingUtilities.invokeLater(() -> finishCommit(result));
        }, "gitmov-commit-" + branch.getRef().getName());
        commitThread = worker;
        worker.start();
    }

    private void updateCommitProgress(String detail, int completed, int total, boolean cancellable) {
        commitCancellable = cancellable;
        commitStatus.setText(detail);
        cancelCommitButton.setEnabled(cancellable);
        if (total > 0) {
            commitProgress.setIndeterminate(false);
            commitProgress.setMaximum(total);
            commitProgress.setValue(Math.min(completed, total));
            commitProgress.setString(completed + " / " + total);
        } else {
            commitProgress.setIndeterminate(true);
            commitProgress.setString(detail);
        }
    }

    private void finishCommit(Exception failure) {
        commitThread = null;
        commitCancellable = false;
        setCommitBusy(false);
        commitProgress.setIndeterminate(false);
        if (failure == null) {
            commitProgress.setValue(commitProgress.getMaximum());
            commitProgress.setString("完成");
            commitStatus.setText("提交完成。现在可以关闭窗口并在主界面重试该引用。");
            info.setText(commitStatus.getText() + "\n状态: " + branch.getStatus());
            notifyChanged();
        } else {
            boolean cancelled = commitCancellationRequested || failure instanceof java.io.InterruptedIOException;
            commitProgress.setString(cancelled ? "已取消" : "失败");
            commitStatus.setText(cancelled ? "提交已取消；工作区修改保留，可再次提交。" : "提交失败: " + failure.getMessage());
            info.setText(commitStatus.getText());
            if (isDisplayable() && !cancelled) {
                JOptionPane.showMessageDialog(this, failure.getMessage(), "提交失败", JOptionPane.ERROR_MESSAGE);
            }
        }
    }

    private void setCommitBusy(boolean busy) {
        commitButton.setEnabled(!busy);
        cancelCommitButton.setEnabled(busy && commitCancellable);
        refreshButton.setEnabled(!busy);
        deleteButton.setEnabled(!busy);
        saveButton.setEnabled(!busy);
        diffButton.setEnabled(!busy);
        tree.setEnabled(!busy);
        text.setEditable(!busy);
        charset.setEnabled(!busy);
        bom.setEnabled(!busy);
        searchButton.setEnabled(!busy);
        searchMode.setEnabled(!busy);
        searchField.setEnabled(!busy);
        fileFilterField.setEnabled(!busy);
        searchResults.setEnabled(!busy);
    }

    private void requestCommitCancellation() {
        Thread worker = commitThread;
        if (worker == null || !commitCancellable) return;
        commitCancellable = false;
        commitCancellationRequested = true;
        cancelCommitButton.setEnabled(false);
        commitStatus.setText("正在取消；当前快照和原始文件不会丢失...");
        worker.interrupt();
    }

    private Charset selectedCharset() {
        try { return Charset.forName(String.valueOf(charset.getSelectedItem())); }
        catch (Exception e) { return StandardCharsets.UTF_8; }
    }

    private void notifyChanged() {
        if (changed != null) SwingUtilities.invokeLater(changed);
    }

    private static final class Font {
        private static final String MONOSPACED = "Monospaced";
        private static final int PLAIN = java.awt.Font.PLAIN;
    }

    private static final class PathTreeCellRenderer extends DefaultTreeCellRenderer {
        @Override
        public java.awt.Component getTreeCellRendererComponent(javax.swing.JTree tree, Object value,
                                                               boolean selected, boolean expanded, boolean leaf,
                                                               int row, boolean hasFocus) {
            super.getTreeCellRendererComponent(tree, value, selected, expanded, leaf, row, hasFocus);
            if (value instanceof DefaultMutableTreeNode) {
                Object userObject = ((DefaultMutableTreeNode) value).getUserObject();
                if (userObject instanceof Path) {
                    Path path = (Path) userObject;
                    Path fileName = path.getFileName();
                    setText(fileName == null ? path.toString() : fileName.toString());
                }
            }
            return this;
        }
    }

    private static final class LineNumberView extends JTextArea implements javax.swing.event.DocumentListener {
        private final JTextArea area;
        private int displayedLineCount = -1;

        private LineNumberView(JTextArea area) {
            this.area = area;
            area.getDocument().addDocumentListener(this);
            setFont(area.getFont());
            setForeground(new java.awt.Color(110, 110, 110));
            setBackground(new java.awt.Color(245, 245, 245));
            setEditable(false);
            setFocusable(false);
            setLineWrap(false);
            setMargin(new java.awt.Insets(area.getMargin().top, 4, area.getMargin().bottom, 6));
            updateLineNumbers();
        }

        @Override public void insertUpdate(javax.swing.event.DocumentEvent e) { updateLineNumbers(); }
        @Override public void removeUpdate(javax.swing.event.DocumentEvent e) { updateLineNumbers(); }
        @Override public void changedUpdate(javax.swing.event.DocumentEvent e) { updateLineNumbers(); }

        private void updateLineNumbers() {
            int lineCount = Math.max(1, area.getLineCount());
            if (lineCount == displayedLineCount) return;
            javax.swing.JViewport viewport = getParent() instanceof javax.swing.JViewport
                    ? (javax.swing.JViewport) getParent() : null;
            java.awt.Point scrollPosition = viewport == null ? null : viewport.getViewPosition();
            displayedLineCount = lineCount;
            int digits = Integer.toString(lineCount).length();
            StringBuilder numbers = new StringBuilder(lineCount * (digits + 1));
            for (int line = 1; line <= lineCount; line++) {
                String value = Integer.toString(line);
                for (int padding = value.length(); padding < digits; padding++) numbers.append(' ');
                numbers.append(value);
                if (line < lineCount) numbers.append('\n');
            }
            setColumns(Math.max(3, digits));
            setText(numbers.toString());
            revalidate();
            if (viewport != null && scrollPosition != null) {
                final javax.swing.JViewport preservedViewport = viewport;
                final java.awt.Point preservedPosition = scrollPosition;
                SwingUtilities.invokeLater(() -> preservedViewport.setViewPosition(preservedPosition));
            }
        }
    }
}
