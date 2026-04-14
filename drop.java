import java.io.*;
import java.net.*;

public class drop{

    private static final int UDP_PORT = 8888;
    private static final int TCP_PORT = 9000;
    private static final String DISCOVERY_REQ = "DISCOVER_LAN_DROP";
    private static final String DISCOVERY_RES = "ACK_LAN_DROP";
    private static final int BUFFER_SIZE = 8192; // 8KB buffer

    public static void main(String[] args) {
        if (args.length == 0) {
            printHelp();
            return;
        }

        String mode = args[0];

        try {
            if (mode.equalsIgnoreCase("-receive")) {
                startReceiver();
            } else if (mode.equalsIgnoreCase("-send") && args.length > 1) {
                File fileToSend = new File(args[1]);
                if (!fileToSend.exists() || !fileToSend.isFile()) {
                    System.out.println("❌ Lỗi: File không tồn tại hoặc đường dẫn không hợp lệ!");
                    return;
                }
                startSender(fileToSend);
            } else {
                printHelp();
            }
        } catch (Exception e) {
            System.err.println("❌ Đã xảy ra lỗi: " + e.getMessage());
            e.printStackTrace();
        }
    }

    private static void printHelp() {
        System.out.println("=== LAN File Drop CLI ===");
        System.out.println("Cách dùng:");
        System.out.println("  Nhận file : java LanDrop -receive");
        System.out.println("  Gửi file  : java LanDrop -send <đường_dẫn_tới_file>");
    }

    private static void startReceiver() throws IOException {
        System.out.println("🎧 [UDP] Đang lắng nghe yêu cầu gửi file trên cổng " + UDP_PORT + "...");
        
        try (DatagramSocket udpSocket = new DatagramSocket(UDP_PORT)) {
            byte[] receiveData = new byte[1024];
            DatagramPacket receivePacket = new DatagramPacket(receiveData, receiveData.length);
            
            udpSocket.receive(receivePacket);
            String message = new String(receivePacket.getData(), 0, receivePacket.getLength());
            
            if (message.equals(DISCOVERY_REQ)) {
                InetAddress senderAddress = receivePacket.getAddress();
                int senderPort = receivePacket.getPort();
                System.out.println("✅ [UDP] Tìm thấy máy gửi tại: " + senderAddress.getHostAddress());

                // 2. Phản hồi lại máy gửi
                byte[] sendData = DISCOVERY_RES.getBytes();
                DatagramPacket sendPacket = new DatagramPacket(sendData, sendData.length, senderAddress, senderPort);
                udpSocket.send(sendPacket);
                
                // 3. Mở TCP Server để nhận file
                receiveFileViaTCP();
            }
        }
    }

    private static void receiveFileViaTCP() throws IOException {
        try (ServerSocket serverSocket = new ServerSocket(TCP_PORT)) {
            System.out.println("📡 [TCP] Đang mở luồng nhận file trên cổng " + TCP_PORT + "...");
            Socket clientSocket = serverSocket.accept();
            System.out.println("🔗 [TCP] Đã kết nối với máy gửi!");

            try (DataInputStream dis = new DataInputStream(clientSocket.getInputStream())) {
                // Đọc Metadata của file (Tên file và Kích thước)
                String fileName = dis.readUTF();
                long fileSize = dis.readLong();
                System.out.println("📦 Đang nhận file: " + fileName + " (" + (fileSize / 1024) + " KB)");

                // Chuẩn bị ghi file xuống ổ cứng (thư mục hiện tại)
                File outputFile = new File("received_" + fileName);
                try (FileOutputStream fos = new FileOutputStream(outputFile);
                     BufferedOutputStream bos = new BufferedOutputStream(fos)) {
                    
                    byte[] buffer = new byte[BUFFER_SIZE];
                    int bytesRead;
                    long totalRead = 0;

                    // Nhận byte và in Progress giả lập
                    while (totalRead < fileSize && (bytesRead = dis.read(buffer, 0, (int) Math.min(buffer.length, fileSize - totalRead))) != -1) {
                        bos.write(buffer, 0, bytesRead);
                        totalRead += bytesRead;
                        
                        // In tiến trình đơn giản
                        int percent = (int) ((totalRead * 100) / fileSize);
                        System.out.print("\r⏳ Tiến trình: " + percent + "%");
                    }
                    System.out.println("\n🎉 [Thành công] File đã được lưu tại: " + outputFile.getAbsolutePath());
                }
            }
        }
    }

    // ==========================================
    // LOGIC DÀNH CHO MÁY GỬI (SENDER)
    // ==========================================
    private static void startSender(File fileToSend) throws IOException {
        System.out.println("🔍 [UDP] Đang tìm kiếm máy nhận trong mạng LAN...");
        
        try (DatagramSocket udpSocket = new DatagramSocket()) {
            udpSocket.setBroadcast(true); // Cho phép gửi Broadcast
            udpSocket.setSoTimeout(5000); // Đợi tối đa 5 giây

            // 1. Bắn Broadcast để tìm máy nhận
            byte[] sendData = DISCOVERY_REQ.getBytes();
            DatagramPacket sendPacket = new DatagramPacket(sendData, sendData.length, InetAddress.getByName("255.255.255.255"), UDP_PORT);
            udpSocket.send(sendPacket);

            // 2. Chờ phản hồi
            byte[] receiveData = new byte[1024];
            DatagramPacket receivePacket = new DatagramPacket(receiveData, receiveData.length);
            
            try {
                udpSocket.receive(receivePacket);
                String response = new String(receivePacket.getData(), 0, receivePacket.getLength());
                
                if (response.equals(DISCOVERY_RES)) {
                    InetAddress receiverAddress = receivePacket.getAddress();
                    System.out.println("✅ [UDP] Đã tìm thấy máy nhận tại IP: " + receiverAddress.getHostAddress());
                    
                    // 3. Tiến hành gửi file qua TCP
                    sendFileViaTCP(receiverAddress, fileToSend);
                }
            } catch (SocketTimeoutException e) {
                System.out.println("❌ [Timeout] Không tìm thấy máy nhận nào đang bật (hết hạn 5 giây).");
            }
        }
    }

    private static void sendFileViaTCP(InetAddress receiverAddress, File fileToSend) throws IOException {
        System.out.println("🚀 [TCP] Đang kết nối và truyền file...");
        
        try (Socket socket = new Socket(receiverAddress, TCP_PORT);
             DataOutputStream dos = new DataOutputStream(socket.getOutputStream());
             FileInputStream fis = new FileInputStream(fileToSend);
             BufferedInputStream bis = new BufferedInputStream(fis)) {
            
            // Gửi Metadata (Tên file và Kích thước)
            dos.writeUTF(fileToSend.getName());
            dos.writeLong(fileToSend.length());
            dos.flush();

            // Đọc file và bơm vào luồng TCP
            byte[] buffer = new byte[BUFFER_SIZE];
            int bytesRead;
            long totalSent = 0;
            long fileSize = fileToSend.length();

            while ((bytesRead = bis.read(buffer)) != -1) {
                dos.write(buffer, 0, bytesRead);
                totalSent += bytesRead;
                
                // In tiến trình đơn giản
                int percent = (int) ((totalSent * 100) / fileSize);
                System.out.print("\r⏳ Đang gửi: " + percent + "%");
            }
            
            dos.flush();
            System.out.println("\n🎉 [Thành công] Đã gửi xong file!");
        }
    }
}