package com.gitmov.ui;

import com.gitmov.model.AuthConfig;

import javax.swing.ButtonGroup;
import javax.swing.JPasswordField;
import javax.swing.JPanel;
import javax.swing.JRadioButton;
import javax.swing.JTextField;
import javax.swing.border.TitledBorder;
import java.awt.FlowLayout;

/** Reusable authentication section for one GitLab endpoint. */
public final class AuthPanel extends JPanel {
    private final JRadioButton tokenMode = new JRadioButton("Token", true);
    private final JRadioButton passwordMode = new JRadioButton("用户名/密码");
    private final JTextField username = new JTextField(12);
    private final JPasswordField secret = new JPasswordField(14);

    public AuthPanel(String title) {
        super(new FlowLayout(FlowLayout.LEFT, 4, 0));
        setBorder(new TitledBorder(title));
        ButtonGroup group = new ButtonGroup();
        group.add(tokenMode);
        group.add(passwordMode);
        add(tokenMode);
        add(passwordMode);
        add(new javax.swing.JLabel("用户名"));
        add(username);
        add(new javax.swing.JLabel("Token/密码"));
        add(secret);
        tokenMode.addActionListener(e -> updateHint());
        passwordMode.addActionListener(e -> updateHint());
        updateHint();
    }

    public AuthConfig getAuthConfig() {
        String value = new String(secret.getPassword());
        if (value.isEmpty()) throw new IllegalArgumentException(getBorderTitle() + "认证信息不能为空");
        if (passwordMode.isSelected() && username.getText().trim().isEmpty()) {
            throw new IllegalArgumentException(getBorderTitle() + "用户名不能为空");
        }
        return new AuthConfig(tokenMode.isSelected() ? AuthConfig.Mode.TOKEN : AuthConfig.Mode.USER_PASSWORD,
                username.getText(), value);
    }

    public AuthConfig getOptionalAuthConfig() {
        if (new String(secret.getPassword()).isEmpty() && username.getText().trim().isEmpty()) return null;
        return getAuthConfig();
    }

    private void updateHint() {
        secret.setToolTipText(tokenMode.isSelected() ? "GitLab Token" : "GitLab 密码");
    }

    private String getBorderTitle() {
        return ((TitledBorder) getBorder()).getTitle();
    }
}
