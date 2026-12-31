package com.jlshell.connectionpack.rdp;

import com.sun.jna.Pointer;
import java.io.ByteArrayInputStream;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.util.HexFormat;

final class RdpCertificate {
    private RdpCertificate() {}

    /** Called only after the native verifier checks this exact leaf against the requested host. */
    static String fingerprint(Pointer pointer, int length) throws GeneralSecurityException {
        if (pointer == null || length <= 0 || length > 65536) throw new CertificateException();
        byte[] der = pointer.getByteArray(0, length);
        var certificate = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(der));
        certificate.checkValidity();
        if (!certificate.getSubjectX500Principal().equals(certificate.getIssuerX500Principal())
                || !MessageDigest.isEqual(der, certificate.getEncoded())) throw new CertificateException();
        certificate.verify(certificate.getPublicKey());
        return HexFormat.ofDelimiter(":").withUpperCase().formatHex(MessageDigest.getInstance("SHA-256").digest(der));
    }
}
