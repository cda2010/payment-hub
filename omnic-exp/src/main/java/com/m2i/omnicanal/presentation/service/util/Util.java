/*
 * To change this license header, choose License Headers in Project Properties.
 * To change this template file, choose Tools | Templates
 * and open the template in the editor.
 */
package com.m2i.omnicanal.presentation.service.util;

import java.io.StringReader;
import java.io.StringWriter;
import java.util.concurrent.ConcurrentHashMap;
import javax.xml.bind.JAXBContext;
import javax.xml.bind.JAXBException;
import javax.xml.bind.Marshaller;
import javax.xml.bind.Unmarshaller;
import javax.xml.bind.annotation.adapters.XmlAdapter;

/**
 *
 * @author cda
 */
public class Util {

    private static final ConcurrentHashMap<Class<?>, JAXBContext> contextes = new ConcurrentHashMap<>();

    private static JAXBContext contexte(Class<?> type) throws JAXBException {
        JAXBContext connu = contextes.get(type);
        if (connu != null) {
            return connu;
        }
        JAXBContext cree = JAXBContext.newInstance(type);
        JAXBContext deja = contextes.putIfAbsent(type, cree);
        return deja == null ? cree : deja;
    }

    public static <T extends String> T marshall(Object classObject, Class<T> resultClass) throws JAXBException {
        JAXBContext context = contexte(classObject.getClass());
        Marshaller marchaller = context.createMarshaller();
        marchaller.setProperty(Marshaller.JAXB_FORMATTED_OUTPUT, Boolean.FALSE);

        StringWriter sw = new StringWriter();
        marchaller.marshal(classObject, sw);

        return (T) (String) sw.toString();
        //return String.format("<?xml version=\"1.0\"?>");
    }

    public static <T extends Object> T unmarshall(String body, Class<T> resultClass) throws JAXBException {

        String strEntry = body.trim();
        StringReader reader = new StringReader(strEntry.replaceAll("<?xml version=\"1.0\"?>", ""));
        JAXBContext context = contexte(resultClass);
        Unmarshaller unmarchaller = context.createUnmarshaller();
        return (T) (Object) unmarchaller.unmarshal(reader);
    }

    public class AdaptorCDATA extends XmlAdapter<String, String> {

        @Override
        public String marshal(String arg0) throws Exception {
            return "<![CDATA[" + arg0 + "]]>";
        }

        @Override
        public String unmarshal(String arg0) throws Exception {
            return arg0;
        }
    }
}
