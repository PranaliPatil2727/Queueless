import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.sql.*;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

public class Main extends JFrame {

    static final String DB_URL = "jdbc:sqlite:C:/Users/PRANALI PATIL/OneDrive/Desktop/Queueless/db.sqlite3";
    static final String ENTRY = "queuelessapp_queueentry";
    static final String SERVICE = "queuelessapp_service";
    static final String STAFF_PASSWORD = "staff123";

    // One item in the service filter drop-down
    static class ServiceItem {
        final int id;
        final String name;
        ServiceItem(int id, String name) { this.id = id; this.name = name; }
        public String toString() { return name; }
    }

    // ----- Queue tab -----
    DefaultTableModel queueModel = new DefaultTableModel(
            new String[]{"ID", "Ticket", "User", "Service", "Status", "Joined"}, 0) {
        public boolean isCellEditable(int r, int c) { return false; }
    };
    JTable queueTable = new JTable(queueModel);
    JComboBox<ServiceItem> filterBox = new JComboBox<>();
    JLabel summary = new JLabel(" ");
    boolean loadingFilter = false;

    // ----- Services tab -----
    DefaultTableModel serviceModel = new DefaultTableModel(
            new String[]{"ID", "Name", "Category", "Avg Time (mins)"}, 0) {
        public boolean isCellEditable(int r, int c) { return false; }
    };
    JTable serviceTable = new JTable(serviceModel);
    JTextField nameField = new JTextField();
    JTextField timeField = new JTextField();
    JComboBox<String> categoryBox = new JComboBox<>(
            new String[]{"College", "Government Office", "Hospital", "Bank"});

    public Main() {
        setTitle("Queueless - Counter Admin");
        setSize(950, 580);
        setDefaultCloseOperation(EXIT_ON_CLOSE);
        setLocationRelativeTo(null);
        queueTable.removeColumn(queueTable.getColumnModel().getColumn(0));

        loadFilter();
        filterBox.addActionListener(e -> {
            if (!loadingFilter) loadQueue();
        });

        JTabbedPane tabs = new JTabbedPane();
        tabs.addTab("Queue", buildQueuePanel());
        tabs.addTab("Services", buildServicePanel());
        add(tabs);

        loadQueue();
        loadServices();

        // Auto-refresh the queue every 10 seconds (silent, no error popups)
        new javax.swing.Timer(10000, e -> loadQueue(true)).start();
    }

    // ================= QUEUE TAB =================
    JPanel buildQueuePanel() {
        JPanel panel = new JPanel(new BorderLayout(10, 10));
        panel.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        JPanel top = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 5));
        top.add(new JLabel("Service:"));
        top.add(filterBox);
        top.add(Box.createHorizontalStrut(20));
        top.add(summary);
        panel.add(top, BorderLayout.NORTH);

        panel.add(new JScrollPane(queueTable), BorderLayout.CENTER);

        JButton callNext = new JButton("Call Next");
        JButton serve = new JButton("Start Serving");
        JButton complete = new JButton("Complete");
        JButton skip = new JButton("Skip");
        JButton refresh = new JButton("Refresh");

        callNext.addActionListener(e -> callNext());
        serve.addActionListener(e -> updateStatus("SERVING"));
        complete.addActionListener(e -> updateStatus("COMPLETED"));
        skip.addActionListener(e -> updateStatus("SKIPPED"));
        refresh.addActionListener(e -> loadQueue());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.CENTER, 10, 5));
        buttons.add(callNext);
        buttons.add(serve);
        buttons.add(complete);
        buttons.add(skip);
        buttons.add(refresh);
        panel.add(buttons, BorderLayout.SOUTH);
        return panel;
    }

    void loadFilter() {
        loadingFilter = true;
        filterBox.removeAllItems();
        filterBox.addItem(new ServiceItem(0, "All services"));
        try (Connection c = DriverManager.getConnection(DB_URL);
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery("SELECT id, name FROM " + SERVICE + " ORDER BY name")) {
            while (rs.next()) {
                filterBox.addItem(new ServiceItem(rs.getInt("id"), rs.getString("name")));
            }
        } catch (SQLException ex) {
            showError(ex);
        }
        loadingFilter = false;
    }

    void loadQueue() { loadQueue(false); }

    void loadQueue(boolean silent) {
        // remember which row is selected so the refresh doesn't lose it
        Integer selectedId = null;
        int sel = queueTable.getSelectedRow();
        if (sel >= 0) selectedId = (Integer) queueModel.getValueAt(sel, 0);

        ServiceItem filter = (ServiceItem) filterBox.getSelectedItem();
        boolean filtered = filter != null && filter.id != 0;

        String sql = "SELECT e.id, e.queue_number, u.username, s.name, e.status, e.joined_at "
                + "FROM " + ENTRY + " e "
                + "JOIN auth_user u ON u.id = e.user_id "
                + "JOIN " + SERVICE + " s ON s.id = e.service_id "
                + "WHERE e.status IN ('WAITING', 'SERVING') "
                + (filtered ? "AND s.id = ? " : "")
                + "ORDER BY s.name, e.queue_number";

        try (Connection c = DriverManager.getConnection(DB_URL);
             PreparedStatement ps = c.prepareStatement(sql)) {
            if (filtered) ps.setInt(1, filter.id);
            try (ResultSet rs = ps.executeQuery()) {
                queueModel.setRowCount(0);
                int waiting = 0, serving = 0;
                while (rs.next()) {
                    String status = rs.getString("status");
                    if (status.equals("WAITING")) waiting++; else serving++;
                    queueModel.addRow(new Object[]{
                            rs.getInt("id"),
                            "Q-" + rs.getInt("queue_number"),
                            rs.getString("username"),
                            rs.getString("name"),
                            status,
                            toLocal(rs.getString("joined_at"))
                    });
                }
                summary.setText("Waiting: " + waiting + "     Serving: " + serving);
            }
        } catch (SQLException ex) {
            if (!silent) showError(ex);
            return;
        }

        if (selectedId != null) {
            for (int i = 0; i < queueModel.getRowCount(); i++) {
                if (selectedId.equals(queueModel.getValueAt(i, 0))) {
                    queueTable.setRowSelectionInterval(i, i);
                    break;
                }
            }
        }
    }

        // Starts a ticket only if it is WAITING and nobody else in the same service is SERVING.
    // One SQL command does the check and the update together.
    boolean startServing(Connection c, int id) throws SQLException {
        String sql = "UPDATE " + ENTRY + " SET status = 'SERVING' "
                + "WHERE id = ? AND status = 'WAITING' "
                + "AND NOT EXISTS (SELECT 1 FROM " + ENTRY + " o "
                + "WHERE o.service_id = " + ENTRY + ".service_id AND o.status = 'SERVING')";
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            ps.setInt(1, id);
            return ps.executeUpdate() == 1;
        }
    }

    void updateStatus(String status) {
        int row = queueTable.getSelectedRow();
        if (row < 0) {
            JOptionPane.showMessageDialog(this, "Select a ticket first.");
            return;
        }
        int id = (Integer) queueModel.getValueAt(row, 0);

        try (Connection c = DriverManager.getConnection(DB_URL)) {
            if (status.equals("SERVING")) {
                if (!startServing(c, id)) {
                    JOptionPane.showMessageDialog(this,
                            "Cannot start this ticket.\n"
                          + "Only a WAITING ticket can start, and only one ticket per service\n"
                          + "can be served at a time. Complete or skip the current one first.");
                    return;
                }
            } else {
                String sql = "UPDATE " + ENTRY + " SET status = ? WHERE id = ?";
                if (status.equals("COMPLETED")) {
                    sql += " AND status = 'SERVING'";      // only a ticket being served can be completed
                }
                try (PreparedStatement ps = c.prepareStatement(sql)) {
                    ps.setString(1, status);
                    ps.setInt(2, id);
                    if (ps.executeUpdate() == 0) {
                        JOptionPane.showMessageDialog(this, "Only a ticket that is being served can be completed.");
                        return;
                    }
                }
            }
        } catch (SQLException ex) {
            showError(ex);
        }
        loadQueue();
    }

    // Calls the lowest-numbered WAITING ticket of the chosen service
    void callNext() {
        ServiceItem filter = (ServiceItem) filterBox.getSelectedItem();
        if (filter == null || filter.id == 0) {
            JOptionPane.showMessageDialog(this, "Choose one service in the Service drop-down first.");
            return;
        }
        try (Connection c = DriverManager.getConnection(DB_URL)) {

            // 1. Is someone already being served in this service?
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT e.queue_number, u.username FROM " + ENTRY + " e "
                            + "JOIN auth_user u ON u.id = e.user_id "
                            + "WHERE e.service_id = ? AND e.status = 'SERVING' LIMIT 1")) {
                ps.setInt(1, filter.id);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) {
                        JOptionPane.showMessageDialog(this,
                                "Q-" + rs.getInt(1) + " (" + rs.getString(2) + ") is still being served.\n"
                              + "Complete or skip that ticket first.");
                        return;
                    }
                }
            }

            // 2. Find the next waiting ticket
            int nextId = -1;
            try (PreparedStatement ps = c.prepareStatement(
                    "SELECT id FROM " + ENTRY
                            + " WHERE service_id = ? AND status = 'WAITING'"
                            + " ORDER BY queue_number LIMIT 1")) {
                ps.setInt(1, filter.id);
                try (ResultSet rs = ps.executeQuery()) {
                    if (rs.next()) nextId = rs.getInt(1);
                }
            }
            if (nextId == -1) {
                JOptionPane.showMessageDialog(this, "No one is waiting for " + filter.name + ".");
                return;
            }

            // 3. Start it (the check runs again inside the database)
            if (!startServing(c, nextId)) {
                JOptionPane.showMessageDialog(this, "Someone else just started a ticket for this service. Press Refresh.");
            }
        } catch (SQLException ex) {
            showError(ex);
        }
        loadQueue();
    }

    // ================= SERVICES TAB =================
    JPanel buildServicePanel() {
        JPanel panel = new JPanel(new BorderLayout(10, 10));
        panel.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        JPanel form = new JPanel(new GridLayout(3, 2, 10, 10));
        form.add(new JLabel("Name:"));
        form.add(nameField);
        form.add(new JLabel("Category:"));
        form.add(categoryBox);
        form.add(new JLabel("Avg time (mins):"));
        form.add(timeField);
        panel.add(form, BorderLayout.NORTH);

        panel.add(new JScrollPane(serviceTable), BorderLayout.CENTER);

        JButton add = new JButton("Add");
        JButton refresh = new JButton("Refresh");
        add.addActionListener(e -> addService());
        refresh.addActionListener(e -> loadServices());

        JPanel buttons = new JPanel(new FlowLayout(FlowLayout.CENTER, 10, 5));
        buttons.add(add);
        buttons.add(refresh);
        panel.add(buttons, BorderLayout.SOUTH);
        return panel;
    }

    void loadServices() {
        serviceModel.setRowCount(0);
        try (Connection c = DriverManager.getConnection(DB_URL);
             Statement st = c.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT id, name, category, average_service_time FROM " + SERVICE + " ORDER BY id")) {
            while (rs.next()) {
                serviceModel.addRow(new Object[]{
                        rs.getInt("id"),
                        rs.getString("name"),
                        rs.getString("category"),
                        rs.getInt("average_service_time")
                });
            }
        } catch (SQLException ex) {
            showError(ex);
        }
    }

    void addService() {
        String name = nameField.getText().trim();
        if (name.isEmpty()) {
            JOptionPane.showMessageDialog(this, "Enter a service name.");
            return;
        }
        int minutes;
        try {
            minutes = Integer.parseInt(timeField.getText().trim());
        } catch (NumberFormatException ex) {
            JOptionPane.showMessageDialog(this, "Avg time must be a number.");
            return;
        }
        try (Connection c = DriverManager.getConnection(DB_URL);
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO " + SERVICE + " (name, category, average_service_time) VALUES (?, ?, ?)")) {
            ps.setString(1, name);
            ps.setString(2, (String) categoryBox.getSelectedItem());
            ps.setInt(3, minutes);
            ps.executeUpdate();
        } catch (SQLException ex) {
            showError(ex);
            return;
        }
        nameField.setText("");
        timeField.setText("");
        loadServices();
        loadFilter();
    }

    // ================= HELPERS =================
    void showError(SQLException ex) {
        JOptionPane.showMessageDialog(this, ex.getMessage(), "Database error", JOptionPane.ERROR_MESSAGE);
    }

    static boolean askPassword() {
        JPasswordField pf = new JPasswordField();
        int choice = JOptionPane.showConfirmDialog(null, pf, "Enter staff password",
                JOptionPane.OK_CANCEL_OPTION, JOptionPane.PLAIN_MESSAGE);
        return choice == JOptionPane.OK_OPTION
                && new String(pf.getPassword()).equals(STAFF_PASSWORD);
    }

    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            if (!askPassword()) {
                JOptionPane.showMessageDialog(null, "Access denied.");
                System.exit(0);
            }
            new Main().setVisible(true);
        });
    }
        static String toLocal(String utc) {
        try {
            LocalDateTime t = LocalDateTime.parse(utc.replace(' ', 'T'));
            return t.atZone(ZoneOffset.UTC)
                    .withZoneSameInstant(ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("dd MMM, hh:mm a"));
        } catch (Exception e) {
            return utc;
        }
    }
}
