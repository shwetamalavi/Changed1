package edu.pesit.bustracker.service;

import edu.pesit.bustracker.dao.CollegeStudentDao;
import edu.pesit.bustracker.model.OfficialCollegeStudent;
import org.apache.poi.ss.usermodel.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

@Service
public class StudentSpreadsheetService {

    private final CollegeStudentDao collegeStudentDao;
    private final CollegeStudentService collegeStudentService;

    public StudentSpreadsheetService(CollegeStudentDao collegeStudentDao, CollegeStudentService collegeStudentService) {
        this.collegeStudentDao = collegeStudentDao;
        this.collegeStudentService = collegeStudentService;
    }

    public byte[] generateExcelTemplate() throws Exception {
        try (Workbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("College Students");
            CellStyle hdrStyle = wb.createCellStyle();
            Font hdrFont = wb.createFont();
            hdrFont.setBold(true);
            hdrStyle.setFont(hdrFont);

            String[] headers = {"Full Name", "USN", "Department", "Year of Study", "Email", "Phone Number", "Pickup Stop"};
            Row hdr = sheet.createRow(0);
            for (int i = 0; i < headers.length; i++) {
                Cell cell = hdr.createCell(i);
                cell.setCellValue(headers[i]);
                cell.setCellStyle(hdrStyle);
            }

            Object[][] samples = {
                {"Kiran Kumar", "4PM23CS018", "Computer Science", "2nd Year", "kiran.cs@pesitm.edu", "9845001122", "Vidyanagar Junction (B.H. Road)"},
                {"Sneha Gowda", "", "Information Science", "1st Year", "sneha.is@pesitm.edu", "9845001133", "Hosmane last circle"}
            };
            for (int r = 0; r < samples.length; r++) {
                Row row = sheet.createRow(r + 1);
                for (int c = 0; c < samples[r].length; c++) {
                    row.createCell(c).setCellValue(String.valueOf(samples[r][c]));
                }
            }
            for (int i = 0; i < headers.length; i++) {
                sheet.autoSizeColumn(i);
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    public byte[] generateCsvTemplate() {
        String csv = String.join("\n",
                "Full Name,USN,Department,Year of Study,Email,Phone Number,Pickup Stop",
                "Kiran Kumar,4PM23CS018,Computer Science,2nd Year,kiran.cs@pesitm.edu,9845001122,Vidyanagar Junction (B.H. Road)",
                "Sneha Gowda,,Information Science,1st Year,sneha.is@pesitm.edu,9845001133,Hosmane last circle"
        ) + "\n";
        return csv.getBytes(StandardCharsets.UTF_8);
    }

    public Map<String, Object> parseAndValidateUpload(MultipartFile file) throws Exception {
        if (file == null || file.isEmpty()) {
            throw new IllegalArgumentException("Please select an Excel (.xlsx) or CSV (.csv) file to upload.");
        }
        String filename = file.getOriginalFilename() != null ? file.getOriginalFilename().toLowerCase(Locale.ROOT) : "";
        List<List<String>> rawRows;
        if (filename.endsWith(".xlsx") || filename.endsWith(".xls")) {
            rawRows = readExcelRows(file);
        } else if (filename.endsWith(".csv") || filename.endsWith(".txt")) {
            rawRows = readCsvRows(file);
        } else {
            throw new IllegalArgumentException("Unsupported file format. Please upload .xlsx or .csv.");
        }

        if (rawRows.size() < 2) {
            throw new IllegalArgumentException("File must contain a header row and at least one student record.");
        }

        List<String> headers = rawRows.get(0);
        int colName = findCol(headers, "full name", "name", "student name");
        int colUsn = findCol(headers, "usn", "roll number", "roll_number");
        int colDept = findCol(headers, "department", "dept", "branch");
        int colYear = findCol(headers, "year of study", "year", "semester");
        int colEmail = findCol(headers, "email", "email address", "official email");
        int colPhone = findCol(headers, "phone number", "phone", "mobile", "mobile number");
        int colStop = findCol(headers, "pickup stop", "stop", "boarding point");

        if (colName < 0 || colDept < 0 || colYear < 0 || colEmail < 0 || colPhone < 0) {
            throw new IllegalArgumentException("Missing required columns. Expected: Full Name, USN (optional), Department, Year of Study, Email, Phone Number, Pickup Stop.");
        }

        List<Map<String, Object>> previewRows = new ArrayList<>();
        Set<String> seenUsns = new HashSet<>();
        Set<String> seenEmails = new HashSet<>();
        int validCount = 0;
        int invalidCount = 0;
        int pendingUsnCount = 0;

        for (int i = 1; i < rawRows.size(); i++) {
            List<String> r = rawRows.get(i);
            if (isBlankRow(r)) continue;

            String fullName = getCol(r, colName);
            String usn = colUsn >= 0 ? getCol(r, colUsn).toUpperCase(Locale.ROOT) : "";
            String dept = getCol(r, colDept);
            String year = getCol(r, colYear);
            String email = getCol(r, colEmail).toLowerCase(Locale.ROOT);
            String phone = getCol(r, colPhone);
            String stop = colStop >= 0 ? getCol(r, colStop) : "";

            String error = collegeStudentService.validateAdminStudentInput(fullName, usn, dept, year, email, phone, null);
            if (error == null && !usn.isEmpty() && !seenUsns.add(usn)) {
                error = "Duplicate USN within uploaded file: " + usn;
            }
            if (error == null && !email.isEmpty() && !seenEmails.add(email)) {
                error = "Duplicate Email within uploaded file: " + email;
            }

            boolean valid = (error == null);
            boolean isPendingUsn = usn.isEmpty();
            if (valid) {
                validCount++;
                if (isPendingUsn) pendingUsnCount++;
            } else {
                invalidCount++;
            }

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("row_number", i + 1);
            item.put("full_name", fullName);
            item.put("usn", usn);
            item.put("department", dept);
            item.put("year_of_study", year);
            item.put("email", email);
            item.put("phone", phone);
            item.put("pickup_stop", stop);
            item.put("usn_status", isPendingUsn ? "USN Pending" : "Verified");
            item.put("valid", valid);
            item.put("error", error);
            previewRows.add(item);
        }

        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("success", true);
        resp.put("rows", previewRows);
        resp.put("total_rows", previewRows.size());
        resp.put("valid_count", validCount);
        resp.put("invalid_count", invalidCount);
        resp.put("pending_usn_count", pendingUsnCount);
        return resp;
    }

    public Map<String, Object> importRows(List<Map<String, Object>> rows) {
        List<Map<String, Object>> imported = new ArrayList<>();
        List<Map<String, Object>> failed = new ArrayList<>();

        if (rows == null) rows = List.of();
        for (int i = 0; i < rows.size(); i++) {
            Map<String, Object> row = rows.get(i);
            String fullName = str(row.get("full_name"));
            String usn = str(row.get("usn")).toUpperCase(Locale.ROOT);
            String dept = str(row.get("department"));
            String year = str(row.get("year_of_study"));
            String email = str(row.get("email")).toLowerCase(Locale.ROOT);
            String phone = str(row.get("phone"));
            String stop = str(row.get("pickup_stop"));
            Object rowNumObj = row.getOrDefault("row_number", i + 1);

            String err = collegeStudentService.validateAdminStudentInput(fullName, usn, dept, year, email, phone, null);
            if (err != null) {
                failed.add(Map.of(
                        "row_number", rowNumObj,
                        "full_name", fullName,
                        "email", email,
                        "usn", usn,
                        "error", err
                ));
                continue;
            }

            try {
                OfficialCollegeStudent created = collegeStudentDao.createOfficialStudent(
                        fullName, usn, dept, year, email, phone, stop, null);
                imported.add(Map.of(
                        "row_number", rowNumObj,
                        "id", created.getId(),
                        "student_id", created.getStudentId(),
                        "usn", created.getUsn() != null ? created.getUsn() : "",
                        "full_name", created.getFullName(),
                        "usn_status", created.getUsnVerificationStatus()
                ));
            } catch (Exception ex) {
                failed.add(Map.of(
                        "row_number", rowNumObj,
                        "full_name", fullName,
                        "email", email,
                        "usn", usn,
                        "error", ex.getMessage() != null ? ex.getMessage() : "Insert failed"
                ));
            }
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("success", true);
        out.put("imported_count", imported.size());
        out.put("failed_count", failed.size());
        out.put("imported", imported);
        out.put("failed", failed);
        return out;
    }

    private static List<List<String>> readExcelRows(MultipartFile file) throws Exception {
        List<List<String>> rows = new ArrayList<>();
        DataFormatter formatter = new DataFormatter(Locale.US);
        try (Workbook wb = WorkbookFactory.create(file.getInputStream())) {
            Sheet sheet = wb.getSheetAt(0);
            int maxCols = 0;
            for (Row r : sheet) {
                if (r.getLastCellNum() > maxCols) maxCols = r.getLastCellNum();
            }
            for (Row r : sheet) {
                List<String> vals = new ArrayList<>();
                for (int c = 0; c < maxCols; c++) {
                    Cell cell = r.getCell(c);
                    vals.add(cell != null ? formatter.formatCellValue(cell).trim() : "");
                }
                rows.add(vals);
            }
        }
        return rows;
    }

    private static List<List<String>> readCsvRows(MultipartFile file) throws Exception {
        List<List<String>> rows = new ArrayList<>();
        try (BufferedReader br = new BufferedReader(new InputStreamReader(file.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.startsWith("\uFEFF")) line = line.substring(1);
                if (line.isBlank()) continue;
                rows.add(parseCsvLine(line));
            }
        }
        return rows;
    }

    private static List<String> parseCsvLine(String line) {
        List<String> cols = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char ch = line.charAt(i);
            if (ch == '"') {
                if (inQuotes && i + 1 < line.length() && line.charAt(i + 1) == '"') {
                    sb.append('"');
                    i++;
                } else {
                    inQuotes = !inQuotes;
                }
            } else if (ch == ',' && !inQuotes) {
                cols.add(sb.toString().trim());
                sb.setLength(0);
            } else {
                sb.append(ch);
            }
        }
        cols.add(sb.toString().trim());
        return cols;
    }

    private static int findCol(List<String> headers, String... names) {
        for (int i = 0; i < headers.size(); i++) {
            String h = headers.get(i).trim().toLowerCase(Locale.ROOT);
            for (String n : names) {
                if (h.equals(n) || h.contains(n)) return i;
            }
        }
        return -1;
    }

    private static String getCol(List<String> row, int idx) {
        return (idx >= 0 && idx < row.size()) ? row.get(idx).trim() : "";
    }

    private static boolean isBlankRow(List<String> row) {
        for (String s : row) {
            if (s != null && !s.isBlank()) return false;
        }
        return true;
    }

    private static String str(Object o) {
        return o == null ? "" : String.valueOf(o).trim();
    }
}
