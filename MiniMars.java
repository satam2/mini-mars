import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class MiniMars {
    private static final Map<String, Integer> OPCODES = createOpcodeMap();

    public static void main(String[] args) throws IOException {
        if (args.length == 0) {
            throw new IllegalArgumentException("Usage: MiniMars file1.txt file2.txt ...");
        }

        for (String inputName : args) {
            Path inputPath = Paths.get(inputName);
            String source = new String(Files.readAllBytes(inputPath), StandardCharsets.UTF_8);
            List<Integer> words = assembleSource(source);
            writeOutput(inputPath, words);
        }
    }

    public static List<Integer> assembleSource(String source) {
        ParsedProgram program = parseSource(source);
        Map<String, Integer> dataLabels = resolveDataLabels(program.dataStatements);
        int textBaseAddress = countDataInitializationWords(program.dataStatements);
        Map<String, Integer> textLabels = resolveTextLabels(program.textStatements, textBaseAddress);

        List<Integer> words = new ArrayList<Integer>();
        emitDataInitialization(program.dataStatements, words);
        emitText(program.textStatements, dataLabels, textLabels, words);
        return words;
    }

    private static void writeOutput(Path inputPath, List<Integer> words) throws IOException {
        StringBuilder builder = new StringBuilder();
        builder.append("v2.0 raw\n");
        for (int i = 0; i < words.size(); i++) {
            if (i > 0) {
                builder.append(' ');
            }
            builder.append(formatWord(words.get(i)));
        }

        Path fileName = inputPath.getFileName();
        if (fileName == null) {
            throw new IllegalArgumentException("Input path must include a file name");
        }
        Path outputPath = inputPath.resolveSibling(fileName.toString() + ".asm");
        Files.write(outputPath, builder.toString().getBytes(StandardCharsets.UTF_8));
    }

    private static ParsedProgram parseSource(String source) {
        if (!source.isEmpty() && source.charAt(0) == '\uFEFF') {
            source = source.substring(1);
        }

        List<DataStatement> dataStatements = new ArrayList<DataStatement>();
        List<TextStatement> textStatements = new ArrayList<TextStatement>();
        Section currentSection = Section.NONE;
        List<String> pendingLabels = new ArrayList<String>();
        String[] lines = source.split("\\R");

        for (int i = 0; i < lines.length; i++) {
            String stripped = stripComment(lines[i]).trim();
            if (stripped.isEmpty()) {
                continue;
            }

            String line = stripped;
            while (true) {
                int colon = line.indexOf(':');
                if (colon <= 0) {
                    break;
                }
                String candidate = line.substring(0, colon).trim();
                if (!isIdentifier(candidate)) {
                    break;
                }
                pendingLabels.add(candidate);
                line = line.substring(colon + 1).trim();
                if (line.isEmpty()) {
                    break;
                }
            }

            if (line.isEmpty()) {
                continue;
            }

            if (line.equalsIgnoreCase(".data")) {
                currentSection = Section.DATA;
                continue;
            }
            if (line.equalsIgnoreCase(".text")) {
                currentSection = Section.TEXT;
                continue;
            }

            if (currentSection == Section.DATA) {
                dataStatements.add(parseDataStatement(line, pendingLabels, i + 1));
                pendingLabels = new ArrayList<String>();
            } else if (currentSection == Section.TEXT) {
                textStatements.add(parseTextStatement(line, pendingLabels, i + 1));
                pendingLabels = new ArrayList<String>();
            } else {
                throw new IllegalArgumentException("Statement outside of .data or .text at line " + (i + 1));
            }
        }

        if (!pendingLabels.isEmpty()) {
            throw new IllegalArgumentException("Dangling label without a statement: " + pendingLabels.get(0));
        }

        return new ParsedProgram(dataStatements, textStatements);
    }

    private static DataStatement parseDataStatement(String line, List<String> labels, int lineNumber) {
        List<String> tokens = tokenizeDirective(line);
        if (tokens.isEmpty()) {
            throw new IllegalArgumentException("Empty data statement at line " + lineNumber);
        }

        String directive = tokens.get(0).toUpperCase(Locale.ROOT);
        if (".BYTE".equals(directive)) {
            if (tokens.size() < 2) {
                throw new IllegalArgumentException(".byte requires at least one value at line " + lineNumber);
            }
            List<Integer> values = new ArrayList<Integer>();
            for (int i = 1; i < tokens.size(); i++) {
                values.add(parseNumber(tokens.get(i)));
            }
            return DataStatement.byteDirective(labels, values, lineNumber);
        }
        if (".SPACE".equals(directive)) {
            if (tokens.size() != 2) {
                throw new IllegalArgumentException(".space requires exactly one value at line " + lineNumber);
            }
            return DataStatement.spaceDirective(labels, parseNumber(tokens.get(1)), lineNumber);
        }

        throw new IllegalArgumentException("Unsupported data directive " + directive + " at line " + lineNumber);
    }

    private static TextStatement parseTextStatement(String line, List<String> labels, int lineNumber) {
        List<String> pieces = splitOperands(line);
        if (pieces.isEmpty()) {
            throw new IllegalArgumentException("Empty text statement at line " + lineNumber);
        }
        String mnemonic = pieces.get(0).toUpperCase(Locale.ROOT);
        List<String> operands = new ArrayList<String>(pieces.subList(1, pieces.size()));
        return new TextStatement(labels, mnemonic, operands, lineNumber);
    }

    private static Map<String, Integer> resolveDataLabels(List<DataStatement> statements) {
        Map<String, Integer> labels = new LinkedHashMap<String, Integer>();
        int address = 0;

        for (DataStatement statement : statements) {
            for (String label : statement.labels) {
                putUniqueLabel(labels, label, address);
            }

            if (statement.kind == DataKind.BYTE) {
                address += statement.byteValues.size();
            } else if (statement.kind == DataKind.SPACE) {
                if (statement.spaceSize < 0) {
                    throw new IllegalArgumentException(".space cannot be negative at line " + statement.lineNumber);
                }
                address += statement.spaceSize;
            }
        }

        return labels;
    }

    private static int countDataInitializationWords(List<DataStatement> statements) {
        int total = 0;
        int address = 0;
        for (DataStatement statement : statements) {
            if (statement.kind == DataKind.BYTE) {
                for (Integer value : statement.byteValues) {
                    total += countInternalLiWords(value.intValue());
                    total += countDataStoreWords(address);
                    address += 1;
                }
            } else if (statement.kind == DataKind.SPACE) {
                address += statement.spaceSize;
            }
        }
        return total;
    }

    private static Map<String, Integer> resolveTextLabels(List<TextStatement> statements, int textBaseAddress) {
        Map<String, Integer> labels = new LinkedHashMap<String, Integer>();
        int address = textBaseAddress;
        for (TextStatement statement : statements) {
            validateMnemonic(statement.mnemonic, statement.lineNumber);
            for (String label : statement.labels) {
                putUniqueLabel(labels, label, address);
            }
            address += 1;
        }
        return labels;
    }

    private static void emitDataInitialization(List<DataStatement> statements, List<Integer> words) {
        int address = 0;
        for (DataStatement statement : statements) {
            if (statement.kind == DataKind.BYTE) {
                for (Integer value : statement.byteValues) {
                    emitInternalLi(1, value.intValue(), words);
                    emitStoreByte(1, address, words);
                    address += 1;
                }
            } else if (statement.kind == DataKind.SPACE) {
                address += statement.spaceSize;
            }
        }
    }

    private static void emitText(
            List<TextStatement> statements,
            Map<String, Integer> dataLabels,
            Map<String, Integer> textLabels,
            List<Integer> words) {
        int pc = words.size();
        for (TextStatement statement : statements) {
            words.add(encodeInstruction(statement, dataLabels, textLabels, pc));
            pc += 1;
        }
    }

    private static int encodeInstruction(
            TextStatement statement,
            Map<String, Integer> dataLabels,
            Map<String, Integer> textLabels,
            int pc) {
        String mnemonic = statement.mnemonic;

        if (isRType(mnemonic)) {
            requireOperandCount(statement, 3);
            int rd = parseRegister(statement.operands.get(0), statement.lineNumber);
            int rs = parseRegister(statement.operands.get(1), statement.lineNumber);
            int rt = parseRegister(statement.operands.get(2), statement.lineNumber);
            return encodeR(mnemonic, rs, rt, rd, 0);
        }

        if ("ADDI".equals(mnemonic)) {
            requireOperandCount(statement, 3);
            int rt = parseRegister(statement.operands.get(0), statement.lineNumber);
            int rs = parseRegister(statement.operands.get(1), statement.lineNumber);
            int immediate = parseNumber(statement.operands.get(2));
            return encodeI(mnemonic, rs, rt, immediate);
        }

        if ("LB".equals(mnemonic) || "SB".equals(mnemonic)) {
            requireOperandCount(statement, 2);
            int rt = parseRegister(statement.operands.get(0), statement.lineNumber);
            MemoryOperand operand = parseMemoryOperand(statement.operands.get(1), statement.lineNumber);
            return encodeI(mnemonic, operand.baseRegister, rt, operand.offset);
        }

        if ("BNE".equals(mnemonic) || "BEQ".equals(mnemonic)) {
            requireOperandCount(statement, 3);
            int rs = parseRegister(statement.operands.get(0), statement.lineNumber);
            int rt = parseRegister(statement.operands.get(1), statement.lineNumber);
            int target = resolveTextTarget(statement.operands.get(2), textLabels, statement.lineNumber);
            int offset = target - (pc + 1);
            return encodeI(mnemonic, rs, rt, offset);
        }

        if ("J".equals(mnemonic)) {
            requireOperandCount(statement, 1);
            int target = resolveTextTarget(statement.operands.get(0), textLabels, statement.lineNumber);
            return encodeJ(mnemonic, target);
        }

        if (dataLabels.containsKey(statement.operands.isEmpty() ? "" : statement.operands.get(0))) {
            throw new IllegalArgumentException("Unexpected data label use in text instruction at line " + statement.lineNumber);
        }

        throw new IllegalArgumentException("Unsupported instruction " + mnemonic + " at line " + statement.lineNumber);
    }

    private static int resolveTextTarget(String token, Map<String, Integer> textLabels, int lineNumber) {
        Integer labelAddress = textLabels.get(token);
        if (labelAddress != null) {
            return labelAddress.intValue();
        }
        return parseNumber(token, lineNumber);
    }

    private static MemoryOperand parseMemoryOperand(String token, int lineNumber) {
        int open = token.indexOf('(');
        int close = token.indexOf(')');
        if (open <= 0 || close != token.length() - 1 || close <= open + 1) {
            throw new IllegalArgumentException("Invalid memory operand " + token + " at line " + lineNumber);
        }
        String offsetToken = token.substring(0, open).trim();
        String registerToken = token.substring(open + 1, close).trim();
        return new MemoryOperand(parseNumber(offsetToken, lineNumber), parseRegister(registerToken, lineNumber));
    }

    private static int parseRegister(String token, int lineNumber) {
        if (token.length() != 2 || token.charAt(0) != '$' || !Character.isDigit(token.charAt(1))) {
            throw new IllegalArgumentException("Invalid register " + token + " at line " + lineNumber);
        }
        int register = token.charAt(1) - '0';
        if (register < 0 || register > 7) {
            throw new IllegalArgumentException("Register out of range " + token + " at line " + lineNumber);
        }
        return register;
    }

    private static int encodeR(String mnemonic, int rs, int rt, int rd, int shamt) {
        int opcode = opcodeFor(mnemonic);
        return (opcode << 12) | (rs << 9) | (rt << 6) | (rd << 3) | shamt;
    }

    private static int encodeI(String mnemonic, int rs, int rt, int immediate) {
        requireSignedRange(immediate, -32, 31, "6-bit immediate");
        int opcode = opcodeFor(mnemonic);
        return (opcode << 12) | (rs << 9) | (rt << 6) | (immediate & 0x3F);
    }

    private static int encodeJ(String mnemonic, int target) {
        requireRange(target, 0, 0x0FFF, "12-bit jump target");
        int opcode = opcodeFor(mnemonic);
        return (opcode << 12) | target;
    }

    private static void emitStoreByte(int valueRegister, int address, List<Integer> words) {
        if (fitsSigned6(address)) {
            words.add(encodeI("SB", 0, valueRegister, address));
            return;
        }

        emitInternalLi(2, address, words);
        words.add(encodeI("SB", 2, valueRegister, 0));
    }

    private static void emitInternalLi(int destinationRegister, int value, List<Integer> words) {
        if (fitsSigned6(value)) {
            words.add(encodeI("ADDI", 0, destinationRegister, value));
            return;
        }

        int upper = value / 4;
        int lower = value % 4;
        emitInternalLi(destinationRegister, upper, words);
        words.add(encodeR("ADD", destinationRegister, destinationRegister, destinationRegister, 0));
        words.add(encodeR("ADD", destinationRegister, destinationRegister, destinationRegister, 0));
        words.add(encodeI("ADDI", destinationRegister, destinationRegister, lower));
    }

    private static int countInternalLiWords(int value) {
        if (fitsSigned6(value)) {
            return 1;
        }

        return countInternalLiWords(value / 4) + 3;
    }

    private static int countDataStoreWords(int address) {
        if (fitsSigned6(address)) {
            return 1;
        }

        return countInternalLiWords(address) + 1;
    }

    private static boolean fitsSigned6(int value) {
        return value >= -32 && value <= 31;
    }

    private static void validateMnemonic(String mnemonic, int lineNumber) {
        if (!OPCODES.containsKey(mnemonic)) {
            throw new IllegalArgumentException("Unsupported instruction " + mnemonic + " at line " + lineNumber);
        }
    }

    private static boolean isRType(String mnemonic) {
        return "AND".equals(mnemonic)
                || "OR".equals(mnemonic)
                || "ADD".equals(mnemonic)
                || "SUB".equals(mnemonic)
                || "SLT".equals(mnemonic)
                || "MUL".equals(mnemonic)
                || "DIV".equals(mnemonic)
                || "NOR".equals(mnemonic);
    }

    private static int opcodeFor(String mnemonic) {
        Integer opcode = OPCODES.get(mnemonic);
        if (opcode == null) {
            throw new IllegalArgumentException("Unsupported instruction " + mnemonic);
        }
        return opcode.intValue();
    }

    private static void requireOperandCount(TextStatement statement, int expected) {
        if (statement.operands.size() != expected) {
            throw new IllegalArgumentException(
                    "Instruction "
                            + statement.mnemonic
                            + " expected "
                            + expected
                            + " operands at line "
                            + statement.lineNumber);
        }
    }

    private static int parseNumber(String token) {
        return parseNumber(token, -1);
    }

    private static int parseNumber(String token, int lineNumber) {
        try {
            if (token.startsWith("0x") || token.startsWith("0X")) {
                return Integer.parseInt(token.substring(2), 16);
            }
            if (token.startsWith("-0x") || token.startsWith("-0X")) {
                return -Integer.parseInt(token.substring(3), 16);
            }
            return Integer.parseInt(token);
        } catch (NumberFormatException ex) {
            if (lineNumber >= 0) {
                throw new IllegalArgumentException("Invalid number " + token + " at line " + lineNumber);
            }
            throw new IllegalArgumentException("Invalid number " + token);
        }
    }

    private static List<String> tokenizeDirective(String line) {
        String normalized = line.replace(",", " ");
        String[] pieces = normalized.trim().split("\\s+");
        if (pieces.length == 1 && pieces[0].isEmpty()) {
            return Collections.emptyList();
        }
        return Arrays.asList(pieces);
    }

    private static List<String> splitOperands(String line) {
        String normalized = line.replace(",", " ");
        String[] parts = normalized.trim().split("\\s+");
        if (parts.length == 1 && parts[0].isEmpty()) {
            return Collections.emptyList();
        }
        return Arrays.asList(parts);
    }

    private static String stripComment(String line) {
        int commentIndex = line.indexOf('#');
        return commentIndex >= 0 ? line.substring(0, commentIndex) : line;
    }

    private static boolean isIdentifier(String token) {
        if (token.isEmpty()) {
            return false;
        }
        if (!Character.isLetter(token.charAt(0)) && token.charAt(0) != '_') {
            return false;
        }
        for (int i = 1; i < token.length(); i++) {
            char c = token.charAt(i);
            if (!Character.isLetterOrDigit(c) && c != '_') {
                return false;
            }
        }
        return true;
    }

    private static void putUniqueLabel(Map<String, Integer> labels, String label, int address) {
        if (labels.containsKey(label)) {
            throw new IllegalArgumentException("Duplicate label " + label);
        }
        labels.put(label, Integer.valueOf(address));
    }

    private static void requireSignedRange(int value, int min, int max, String fieldName) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(fieldName + " out of range: " + value);
        }
    }

    private static void requireRange(int value, int min, int max, String fieldName) {
        if (value < min || value > max) {
            throw new IllegalArgumentException(fieldName + " out of range: " + value);
        }
    }

    private static String formatWord(int word) {
        return String.format(Locale.ROOT, "%04X", word & 0xFFFF);
    }

    private static Map<String, Integer> createOpcodeMap() {
        Map<String, Integer> opcodes = new HashMap<String, Integer>();
        opcodes.put("AND", Integer.valueOf(0));
        opcodes.put("OR", Integer.valueOf(1));
        opcodes.put("ADD", Integer.valueOf(2));
        opcodes.put("ADDI", Integer.valueOf(3));
        opcodes.put("LB", Integer.valueOf(4));
        opcodes.put("SB", Integer.valueOf(5));
        opcodes.put("SUB", Integer.valueOf(6));
        opcodes.put("SLT", Integer.valueOf(7));
        opcodes.put("MUL", Integer.valueOf(8));
        opcodes.put("DIV", Integer.valueOf(9));
        opcodes.put("NOR", Integer.valueOf(12));
        opcodes.put("BNE", Integer.valueOf(13));
        opcodes.put("BEQ", Integer.valueOf(14));
        opcodes.put("J", Integer.valueOf(15));
        return opcodes;
    }

    private enum Section {
        NONE,
        DATA,
        TEXT
    }

    private enum DataKind {
        BYTE,
        SPACE
    }

    private static final class ParsedProgram {
        private final List<DataStatement> dataStatements;
        private final List<TextStatement> textStatements;

        private ParsedProgram(List<DataStatement> dataStatements, List<TextStatement> textStatements) {
            this.dataStatements = dataStatements;
            this.textStatements = textStatements;
        }
    }

    private static final class DataStatement {
        private final List<String> labels;
        private final DataKind kind;
        private final List<Integer> byteValues;
        private final int spaceSize;
        private final int lineNumber;

        private DataStatement(
                List<String> labels, DataKind kind, List<Integer> byteValues, int spaceSize, int lineNumber) {
            this.labels = new ArrayList<String>(labels);
            this.kind = kind;
            this.byteValues = byteValues;
            this.spaceSize = spaceSize;
            this.lineNumber = lineNumber;
        }

        private static DataStatement byteDirective(List<String> labels, List<Integer> values, int lineNumber) {
            return new DataStatement(labels, DataKind.BYTE, new ArrayList<Integer>(values), 0, lineNumber);
        }

        private static DataStatement spaceDirective(List<String> labels, int size, int lineNumber) {
            return new DataStatement(labels, DataKind.SPACE, Collections.<Integer>emptyList(), size, lineNumber);
        }
    }

    private static final class TextStatement {
        private final List<String> labels;
        private final String mnemonic;
        private final List<String> operands;
        private final int lineNumber;

        private TextStatement(List<String> labels, String mnemonic, List<String> operands, int lineNumber) {
            this.labels = new ArrayList<String>(labels);
            this.mnemonic = mnemonic;
            this.operands = new ArrayList<String>(operands);
            this.lineNumber = lineNumber;
        }
    }

    private static final class MemoryOperand {
        private final int offset;
        private final int baseRegister;

        private MemoryOperand(int offset, int baseRegister) {
            this.offset = offset;
            this.baseRegister = baseRegister;
        }
    }
}
