package com.gitmov.ui;

import com.gitmov.model.BranchWorktree;

import javax.swing.table.AbstractTableModel;
import java.util.ArrayList;
import java.util.List;

public final class BranchTableModel extends AbstractTableModel {
    private final String[] columns = {"类型", "名称", "状态", "尝试次数", "已修改和提交的文件", "消息"};
    private final List<BranchWorktree> rows = new ArrayList<BranchWorktree>();

    public void setRows(Iterable<BranchWorktree> values) {
        rows.clear();
        for (BranchWorktree value : values) rows.add(value);
        fireTableDataChanged();
    }

    public BranchWorktree getRow(int row) {
        return row >= 0 && row < rows.size() ? rows.get(row) : null;
    }

    public void refresh(BranchWorktree ref) {
        int index = rows.indexOf(ref);
        if (index >= 0) fireTableRowsUpdated(index, index);
    }

    @Override public int getRowCount() { return rows.size(); }
    @Override public int getColumnCount() { return columns.length; }
    @Override public String getColumnName(int column) { return columns[column]; }

    @Override
    public Object getValueAt(int rowIndex, int columnIndex) {
        BranchWorktree row = rows.get(rowIndex);
        switch (columnIndex) {
            case 0: return row.getRef().getType() == com.gitmov.model.RefInfo.Type.BRANCH ? "分支" : "标签";
            case 1: return row.getRef().getName();
            case 2: return row.getStatus();
            case 3: return row.getAttempts();
            case 4: return row.getToolTrackedDisplayFiles().isEmpty() ? "" : String.join(", ", row.getToolTrackedDisplayFiles());
            default: return row.getMessage();
        }
    }
}
