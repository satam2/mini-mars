import java.io.*;
import java.util.*;

/**
 * Mini-MIPS assembler for processing assembly files into machine code.
 * @author Misbah Syed, Sandy Tam
 * @version 2026-04-04
 */
public class MiniMarsComplete {

    static class Operation {
        String mnemonic;
        List<String> operands;
        Operation(String m, List<String> ops){ mnemonic=m; operands=new ArrayList<>(ops); }
    }

    static Map<String,Integer> opCodeMap = new HashMap<>();
    static {
        opCodeMap.put("AND",0); 
        opCodeMap.put("OR",1); 
        opCodeMap.put("ADD",2);
        opCodeMap.put("ADDI",3); 
        opCodeMap.put("LB",4); 
        opCodeMap.put("SB",5);
        opCodeMap.put("SUB",6); 
        opCodeMap.put("SLT",7); 
        opCodeMap.put("MUL",8);
        opCodeMap.put("DIV",9); 
        opCodeMap.put("NOR",12);
        opCodeMap.put("BNE",13); 
        opCodeMap.put("BEQ",14); 
        opCodeMap.put("J",15);
    }

    /**
     * Converts register name to its integer value.
     *
     * @param reg Register name
     * @return Integer representation of the register
     */
    static int getRegister(String reg) {
        reg = reg.trim().replace(",", "");
        if (reg.equals("$zero")) return 0;
        return Integer.parseInt(reg.substring(1));
    }

    /**
     * Checks if a number fits within the 6-bit signed immediate range.
     *
     * @param value The number to check
     * @return True if the number fits within the range, otherwise false
     */
    static boolean isInRange(int value) { return value >= -32 && value <= 31; }

    /**
     * Expands a single operation (instruction) into more detailed machine instructions.
     *
     * @param op The operation to expand
     * @param labelData Label to memory address mappings
     * @param labelAddr Label to program counter mappings
     * @return A list of expanded instructions
     */
    static List<Operation> transformInstruction(Operation op, Map<String,Integer> labelData, Map<String,Integer> labelAddr) {
        List<Operation> expandedOps = new ArrayList<>();
        String mnemonic = op.mnemonic;
        List<String> operands = op.operands;

        switch(mnemonic) {
            case "LABEL": expandedOps.add(op); break;
            case "NOP":
                expandedOps.add(new Operation("AND", List.of("$0", "$0", "$0")));
                break;
            case "MOVE":
                expandedOps.add(new Operation("ADD", List.of(operands.get(0), "$0", operands.get(1))));
                break;
            case "SLL": {
                String destination = operands.get(0), source = operands.get(1);
                int shiftAmount = Integer.parseInt(operands.get(2));
                expandedOps.add(new Operation("ADD", List.of(destination, "$0", source)));
                for (int i = 0; i < shiftAmount; i++) {
                    expandedOps.add(new Operation("ADD", List.of(destination, destination, destination)));
                }
                break;
            }
            case "LA": {
                String dest = operands.get(0);
                String label = operands.get(1);
                int address = 0;
                if (labelData != null && labelData.containsKey(label)) address = labelData.get(label);
                else if (labelAddr != null && labelAddr.containsKey(label)) address = labelAddr.get(label);
                expandedOps.addAll(encodeLiteral(dest, address));
                break;
            }
            case "LI": {
                String dest = operands.get(0);
                int value = 0;
                try { value = Integer.parseInt(operands.get(1)); } catch (NumberFormatException e) { value = 0; }
                expandedOps.addAll(encodeLiteral(dest, value));
                break;
            }
            case "ADDI": {
                String dest = operands.get(0), src = operands.get(1);
                int immediate = Integer.parseInt(operands.get(2));
                if (isInRange(immediate)) {
                    expandedOps.add(op);
                } else {
                    expandedOps.add(new Operation("ADDI", List.of(dest, "$0", "" + (immediate / 4))));
                    expandedOps.add(new Operation("ADD", List.of(dest, dest, dest)));
                    expandedOps.add(new Operation("ADD", List.of(dest, dest, dest)));
                    expandedOps.add(new Operation("ADDI", List.of(dest, dest, "" + (immediate % 4))));
                    expandedOps.add(new Operation("ADD", List.of(dest, src, dest)));
                }
                break;
            }
            case "STOP":
                expandedOps.add(new Operation("BEQ", List.of("$7", "$7", "-1")));
                break;
            default:
                expandedOps.add(op);
        }
        return expandedOps;
    }

    /**
     * Converts a literal value into machine-readable instruction encoding.
     *
     * @param destination The destination register
     * @param value The value to encode
     * @return A list of instructions that encode the value
     */
    static List<Operation> encodeLiteral(String destination, int value) {
        List<Operation> encodedOps = new ArrayList<>();
        if (isInRange(value)) {
            encodedOps.add(new Operation("ADDI", List.of(destination, "$0", "" + value)));
        } else {
            encodedOps.add(new Operation("ADDI", List.of(destination, "$0", "" + (value / 4))));
            encodedOps.add(new Operation("ADD", List.of(destination, destination, destination)));
            encodedOps.add(new Operation("ADD", List.of(destination, destination, destination)));
            encodedOps.add(new Operation("ADDI", List.of(destination, destination, "" + (value % 4))));
        }
        return encodedOps;
    }

    /**
     * Converts an operation into machine code.
     *
     * @param op The operation to encode
     * @param labelAddr Label to program counter mappings
     * @param programCounter Current program counter
     * @return The encoded machine code word
     */
    static int generateMachineCode(Operation op, Map<String, Integer> labelAddr, int programCounter) {
        int opcode = opCodeMap.getOrDefault(op.mnemonic, 0);
        List<String> operands = op.operands;

        switch(op.mnemonic) {
            case "ADD": case "SUB": case "AND": case "OR":
            case "SLT": case "MUL": case "DIV": case "NOR": {
                int rd = getRegister(operands.get(0)), rs = getRegister(operands.get(1)), rt = getRegister(operands.get(2));
                return (opcode << 12) | (rs << 9) | (rt << 6) | (rd << 3);
            }
            case "ADDI": {
                int rt = getRegister(operands.get(0)), rs = getRegister(operands.get(1));
                int immediate = Integer.parseInt(operands.get(2));
                return (opcode << 12) | (rs << 9) | (rt << 6) | (immediate & 0x3F);
            }
            case "BEQ": case "BNE": {
                int rs = getRegister(operands.get(0)), rt = getRegister(operands.get(1));
                String value = operands.get(2);
                int immediate;
                if (labelAddr.containsKey(value)) immediate = labelAddr.get(value) - (programCounter + 1);
                else immediate = Integer.parseInt(value);
                return (opcode << 12) | (rs << 9) | (rt << 6) | (immediate & 0x3F);
            }
            case "LB": case "SB": {
                int rt = getRegister(operands.get(0)), offset = Integer.parseInt(operands.get(1)), rs = getRegister(operands.get(2));
                return (opcode << 12) | (rs << 9) | (rt << 6) | (offset & 0x3F);
            }
            case "J": {
                String value = operands.get(0);
                int address;
                if (labelAddr.containsKey(value)) address = labelAddr.get(value);
                else address = Integer.parseInt(value);
                return (opcode << 12) | (address & 0xFFF);
            }
        }
        return 0;
    }

    /**
     * Processes an assembly file and assembles it into machine code.
     *
     * @param filename The name of the file to process
     * @throws Exception If an error occurs during file processing
     */
    static void processAssemblyFile(String filename) throws Exception {
        List<Operation> instructionList = new ArrayList<>();
        Map<String, Integer> labelMemory = new LinkedHashMap<>();

        BufferedReader reader = new BufferedReader(new FileReader(filename));
        String line;
        boolean inDataSection = false, inTextSection = false;
        int memoryAddress = 0;

        while ((line = reader.readLine()) != null) {
            line = line.split("#")[0].trim();
            if (line.isEmpty()) continue;

            String normalized = line.toLowerCase().replaceAll("\\s+", "");
            if (normalized.equals(".data")) { inDataSection = true; inTextSection = false; continue; }
            if (normalized.equals(".text")) { inTextSection = true; inDataSection = false; continue; }

            if (inDataSection) {
                String label = null, remaining = line;
                if (line.contains(":")) {
                    int idx = line.indexOf(':');
                    label = line.substring(0, idx).trim();
                    remaining = line.substring(idx + 1).trim();
                }
                if (label != null) labelMemory.put(label, memoryAddress);

                if (remaining.matches("(?i)\\.\\s*byte.*")) {
                    String values = remaining.replaceFirst("(?i)\\.\\s*byte", "").trim();
                    for (String v : values.split(",")) {
                        v = v.trim();
                        if (!v.isEmpty()) {
                            int val = Integer.parseInt(v);
                            instructionList.add(new Operation("LI", List.of("$1", "" + val)));
                            instructionList.add(new Operation("SB", List.of("$1", "" + memoryAddress, "$0")));
                            memoryAddress++;
                        }
                    }
                } else if (remaining.matches("(?i)\\.\\s*space.*")) {
                    String value = remaining.replaceFirst("(?i)\\.\\s*space", "").trim();
                    memoryAddress += Integer.parseInt(value);
                }
                continue;
            }

            if (!inTextSection) continue;

            while (line.contains(":")) {
                int idx = line.indexOf(':');
                String lbl = line.substring(0, idx).trim();
                instructionList.add(new Operation("LABEL", List.of(lbl)));
                line = line.substring(idx + 1).trim();
                if (line.isEmpty()) break;
            }
            if (line.isEmpty()) continue;

            String[] tokens = line.split("\\s+", 2);
            String mnemonic = tokens[0].toUpperCase();
            List<String> operands = new ArrayList<>();
            if (tokens.length > 1) {
                String remaining = tokens[1].trim();
                if (mnemonic.equals("LB") || mnemonic.equals("SB")) {
                    remaining = remaining.replace(",", " ").trim();
                    int openParenthesis = remaining.indexOf('(');
                    int closeParenthesis = remaining.indexOf(')');
                    if (openParenthesis >= 0 && closeParenthesis >= 0) {
                        String beforeParenthesis = remaining.substring(0, openParenthesis).trim();
                        String rs = remaining.substring(openParenthesis + 1, closeParenthesis).trim();
                        String[] before = beforeParenthesis.split("\\s+");
                        operands.add(before[0]);
                        operands.add(before[1]);
                        operands.add(rs);
                    } else {
                        for (String s : remaining.split("\\s+")) if (!s.isEmpty()) operands.add(s);
                    }
                } else {
                    remaining = remaining.replace(",", " ");
                    for (String s : remaining.split("\\s+")) if (!s.isEmpty()) operands.add(s);
                }
            }
            instructionList.add(new Operation(mnemonic, operands));
        }
        reader.close();

        List<Operation> phaseOne = new ArrayList<>();
        for (Operation op : instructionList) phaseOne.addAll(transformInstruction(op, labelMemory, null));

        Map<String, Integer> labelAddr = new LinkedHashMap<>();
        int programCounter = 0;
        for (Operation op : phaseOne) {
            if (op.mnemonic.equals("LABEL")) labelAddr.put(op.operands.get(0), programCounter);
            else programCounter++;
        }

        List<Operation> phaseTwo = new ArrayList<>();
        for (Operation op : instructionList) phaseTwo.addAll(transformInstruction(op, labelMemory, labelAddr));

        labelAddr.clear();
        programCounter = 0;
        for (Operation op : phaseTwo) {
            if (op.mnemonic.equals("LABEL")) labelAddr.put(op.operands.get(0), programCounter);
            else programCounter++;
        }

        List<String> hexInstructions = new ArrayList<>();
        programCounter = 0;
        for (Operation op : phaseTwo) {
            if (op.mnemonic.equals("LABEL")) continue;
            int word = generateMachineCode(op, labelAddr, programCounter);
            hexInstructions.add(String.format("%04X", word & 0xFFFF));
            programCounter++;
        }

        PrintWriter writer = new PrintWriter(new FileWriter(filename + ".asm"));
        writer.println("v2.0 raw");
        writer.println(String.join(" ", hexInstructions));
        writer.close();
    }

    /**
     * Entry point for processing assembly files.
     *
     * @param args List of file names to process
     * @throws Exception If an error occurs during file processing
     */
    public static void main(String[] args) throws Exception {
        for (String file : args) processAssemblyFile(file);
    }
}