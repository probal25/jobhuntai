package com.localjobagent.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.core.io.FileSystemResource;
import org.springframework.stereotype.Service;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;
import java.nio.file.Path;

/**
 * Sends the tailored PDF resume and the job link to the user's own address.
 */
@Service
public class EmailService {

    private static final Logger log = LoggerFactory.getLogger(EmailService.class);
    private final JavaMailSender mailSender;

    @Value("${spring.mail.username:}")
    private String fromEmail;

    public EmailService(JavaMailSender mailSender) {
        this.mailSender = mailSender;
    }

    /**
     * Sends the PDF to {@code spring.mail.username} (sending to self).
     *
     * @throws IllegalStateException if no mail account is configured
     * @throws MessagingException    if the message cannot be built
     * @throws org.springframework.mail.MailException if sending fails (auth, network, ...)
     */
    public void sendTailoredResume(String jobTitle, String jobLink, Path pdfPath) throws MessagingException {
        if (fromEmail == null || fromEmail.isBlank()) {
            throw new IllegalStateException("No mail account configured (spring.mail.username is empty)");
        }
        MimeMessage message = mailSender.createMimeMessage();
        MimeMessageHelper helper = new MimeMessageHelper(message, true);

        helper.setFrom(fromEmail);
        helper.setTo(fromEmail);
        helper.setSubject("Tailored resume: " + jobTitle);
        helper.setText(String.format(
                "Hello,\n\nYour tailored resume for %s is ready.\n\n" +
                "Job link: %s\n\n" +
                "The PDF is attached. Good luck with the application!",
                jobTitle, jobLink));
        helper.addAttachment("Tailored_Resume.pdf", new FileSystemResource(pdfPath.toFile()));

        mailSender.send(message);
        log.info("EmailService: sent tailored resume for {}", jobTitle);
    }
}
