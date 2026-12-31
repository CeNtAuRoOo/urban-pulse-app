package es.grupo18.urbanpulse.shared.mail;

import java.util.Properties;

import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mail.javamail.JavaMailSender;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;

import es.grupo18.urbanpulse.auth.mail.EmailVerificationRequested;
import es.grupo18.urbanpulse.auth.mail.VerificationEmailListener;
import es.grupo18.urbanpulse.shared.observability.OperationMetrics;

import io.micrometer.core.instrument.simple.SimpleMeterRegistry;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(OutputCaptureExtension.class)
class SmtpEmailSenderTest {
    private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
    private final OperationMetrics metrics = new OperationMetrics(registry);

    @Test
    void listenerContainsUnexpectedAdapterFailuresWithoutExposingEventOrCause(CapturedOutput output) {
        var sender = mock(EmailSender.class);
        doThrow(new IllegalStateException("PRIVATE_SMTP_SECRET")).when(sender).send(any());
        new VerificationEmailListener(sender).send(new EmailVerificationRequested("private@example.org", "01234567"));
        assertThat(output.getAll()).contains("VERIFICATION_EMAIL_INTERNAL_ERROR").doesNotContain("PRIVATE_SMTP_SECRET",
                "private@example.org", "01234567");
    }

    @Test
    void buildsUtf8MultipartWithConfiguredFromAndPlainAndHtmlAlternatives() throws Exception {
        var mail = mock(JavaMailSender.class);
        when(mail.createMimeMessage()).thenReturn(new MimeMessage(Session.getInstance(new Properties())));
        var sender = new SmtpEmailSender(metrics, mail, new MailProperties("no-reply@urbanpulse.test"));
        sender.send(new EmailMessage("registered@example.org", "Verifica tu correo", "Código: 01234567",
                "<p>Código: <strong>01234567</strong></p>"));
        var capture = ArgumentCaptor.forClass(MimeMessage.class);
        verify(mail).send(capture.capture());
        assertThat(registry.get("urbanpulse.operation").tag("operation", "smtp_send").tag("outcome", "success").timer()
                .count()).isOne();
        MimeMessage message = capture.getValue();
        message.saveChanges();
        assertThat(message.getAllRecipients()).containsExactly(new InternetAddress("registered@example.org"));
        assertThat(message.getFrom()).containsExactly(new InternetAddress("no-reply@urbanpulse.test"));
        assertThat(message.getSubject()).isEqualTo("Verifica tu correo");
        String content = extractText(message);
        assertThat(content).contains("Código: 01234567", "<strong>01234567</strong>");
    }

    private String extractText(Part part) throws Exception {
        if (part.getContent() instanceof Multipart multipart) {
            StringBuilder text = new StringBuilder();
            for (int i = 0; i < multipart.getCount(); i++)
                text.append(extractText(multipart.getBodyPart(i)));
            return text.toString();
        }
        return part.getContent().toString();
    }
}
