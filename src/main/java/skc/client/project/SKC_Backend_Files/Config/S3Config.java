package skc.client.project.SKC_Backend_Files.Config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.signer.Presigner;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;

@Configuration
public class S3Config {

	
	@Value("${AWS_ACCESS_KEY:${aws.accessKey:${aws.access-key:}}}")
	private String accessKey;

	@Value("${AWS_SECRET_KEY:${aws.secretKey:${aws.secret-key:}}}")
	private String secretKey;
	
	@Value("${AWS_REGION:${aws.region:eu-north-1}}")
	private String region;
	
	@Bean
	public S3Client s3Client() { 
		AwsBasicCredentials credential= AwsBasicCredentials.create(accessKey, secretKey);
	
	return S3Client.builder().region(Region.of(region)).credentialsProvider( StaticCredentialsProvider.create(credential)
			).build();
	}
	
	   @Bean
	    public S3Presigner s3presigner() {
	    	AwsBasicCredentials credential=  AwsBasicCredentials.create(accessKey, secretKey);
	    	
	    	return S3Presigner.builder()
	    			.region(Region.of(region))
	    			.credentialsProvider(StaticCredentialsProvider.create(credential))
	    			.build();
	    }
}
