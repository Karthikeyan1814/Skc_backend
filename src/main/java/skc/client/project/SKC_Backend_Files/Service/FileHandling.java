package skc.client.project.SKC_Backend_Files.Service;

import java.io.IOException;
import java.sql.Date;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import skc.client.project.SKC_Backend_Files.Repo.AdminRepo;
import skc.client.project.SKC_Backend_Files.Repo.ClientRepo;
import skc.client.project.SKC_Backend_Files.Repo.FileRepo;
import skc.client.project.SKC_Backend_Files.Wrapper.AuthUser;
import skc.client.project.SKC_Backend_Files.dto.AdditionalFileInfo;
import skc.client.project.SKC_Backend_Files.dto.PresignUploadInfo;
import skc.client.project.SKC_Backend_Files.entity.Admin;
import skc.client.project.SKC_Backend_Files.entity.Client;
import skc.client.project.SKC_Backend_Files.entity.FileEntity;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.s3.presigner.model.PresignedPutObjectRequest;
import software.amazon.awssdk.services.s3.presigner.model.PutObjectPresignRequest;

@Service
public class FileHandling {

	@Autowired
	private S3Client s3Client;
	
	@Autowired
	private FileRepo fileRepo;
	
	@Autowired 
	private AdminRepo adminRepo;
	
	@Autowired
	private ClientRepo clientRepo;

	@Autowired
	private S3Presigner presigner;
	
	@Value("${aws.bucketName}")
	private String bucketname;

	private static final Set<String> ALLOWED_EXTENSIONS = Set.of(
			"pdf", "png", "jpg", "jpeg", "webp", "gif",
			"doc", "docx", "xls", "xlsx", "csv", "txt",
			"ppt", "pptx", "zip", "json"
	);

	private String sanitizeFileName(String name) {
		if (name == null || name.isBlank()) {
			return "document";
		}
		String base = name.replace("\\", "/");
		int slashIdx = base.lastIndexOf('/');
		if (slashIdx >= 0) {
			base = base.substring(slashIdx + 1);
		}
		base = base.replace("..", "")
				.replaceAll("[\\r\\n\\t\\u0000-\\u001f\"]", "")
				.replaceAll("[^a-zA-Z0-9._\\- ()]", "_")
				.trim();
		return base.isEmpty() ? "document" : base;
	}

	private boolean isAllowedFileExtension(String fileName) {
		if (fileName == null) return false;
		int dot = fileName.lastIndexOf('.');
		if (dot < 0 || dot == fileName.length() - 1) return false;
		return ALLOWED_EXTENSIONS.contains(fileName.substring(dot + 1).toLowerCase(Locale.ROOT));
	}
	
	
	public String setFile(MultipartFile file,Long id) throws IOException {
		String safeName = sanitizeFileName(file.getOriginalFilename());
		if (!isAllowedFileExtension(safeName)) {
			throw new IllegalArgumentException("Unsupported or unsafe file type");
		}

		FileEntity entity= new FileEntity();
		
		entity.setFileName(safeName);
		entity.setContentType(file.getContentType());
		entity.setSize(file.getSize());
		
		entity.setCreatedAt(LocalDateTime.now());
		
//		entity.setUserName(userdetails.getName());
//		entity.setUserEmail(userdetails.getEmail());
//		entity.setUserMobile(userdetails.getMobile());
//		entity.setStatus(userdetails.getStatus());
		
		String objectKey = UUID.randomUUID() + "_" + safeName;
		
		PutObjectRequest request =
		        PutObjectRequest.builder()
		                .bucket(bucketname)
		                .key(objectKey)
		                .contentType(file.getContentType())
		                .build();
		
		s3Client.putObject(
		        request,
		        RequestBody.fromBytes(file.getBytes())
		);
		
		entity.setObjectKey(objectKey);
		
		fileRepo.save(entity);
		return "File Saved Successfully";	
	}
	
	public ResponseEntity<byte []> downloadfile(Long id){
		
		FileEntity file=fileRepo.findById(id).orElseThrow();
		
		String objkey=file.getObjectKey();
		
		GetObjectRequest objrequest= GetObjectRequest.builder().bucket(bucketname)
				.key(objkey).build();
		
		ResponseBytes<GetObjectResponse> objBytes = s3Client.getObjectAsBytes(objrequest); //this download the file from AWS 
		
		byte[] data=objBytes.asByteArray(); // Store the file into Spring Memory
		
		return ResponseEntity.ok()
				.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=\"" + sanitizeFileName(file.getFileName()) + "\"")
				.header("X-Content-Type-Options", "nosniff")
				.contentType(MediaType.APPLICATION_OCTET_STREAM)
				.body(data);
		
		
	}
	
	
	
	public ResponseEntity<Object> GenerateUploadURL(PresignUploadInfo fileInfo , AuthUser user ){
		
		String safeName = sanitizeFileName(fileInfo.getFilename());
		if (!isAllowedFileExtension(safeName)) {
			return ResponseEntity.badRequest().body(Map.of("status", "failed", "message", "Unsupported file type"));
		}

		// create the Object Key
		Date timeStamp = new Date(System.currentTimeMillis());
		
		String Key = user.getRole()+"/"+user.getUsername()+"/"+UUID.randomUUID()+"_"+safeName+"/"+timeStamp;
		
		PutObjectRequest putrequest = PutObjectRequest.builder().bucket(bucketname).key(Key).build();
		
		PutObjectPresignRequest presignrequest = PutObjectPresignRequest.builder().signatureDuration(Duration.ofMinutes(2)).putObjectRequest(putrequest).build();
		
		PresignedPutObjectRequest request = presigner.presignPutObject(presignrequest);
		
		String Url = request.url().toString();
		
		Map<String,String >response= new HashMap<>();
		
		if(Url.isEmpty()) {
			response.put("status", "failed");
			response.put("message","Temporary Url Generation Failed , Try Again ");
			return ResponseEntity.badRequest().body(response);
		}
		
		response.put("status", "success");
		response.put("Url", Url);
		response.put("ObjectKey", Key);
		return ResponseEntity.ok(response);
		
	}
	
	
	
	
	
	
	
	
	
	
	
	
	

}
