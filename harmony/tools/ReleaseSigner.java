import com.ohos.hapsigntool.HapSignTool;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

// The signing password must never appear in a process command line or build log.
class ReleaseSigner {
    public static void main(String[] args) throws Exception {
        var reader = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8));
        var password = reader.readLine();
        if (args.length != 5 || password == null || password.isBlank()) {
            throw new IllegalArgumentException("Missing release input");
        }
        HapSignTool.main(new String[]{
            "sign-app", "-mode", "localSign", "-signAlg", "SHA256withECDSA",
            "-keyAlias", "dzhz-release", "-keystoreFile", args[0],
            "-appCertFile", args[1], "-profileFile", args[2],
            "-inFile", args[3], "-outFile", args[4],
            "-keystorePwd", password, "-keyPwd", password
        });
    }
}
