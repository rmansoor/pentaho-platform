/*!
 *
 * This program is free software; you can redistribute it and/or modify it under the
 * terms of the GNU Lesser General Public License, version 2.1 as published by the Free Software
 * Foundation.
 *
 * You should have received a copy of the GNU Lesser General Public License along with this
 * program; if not, you can obtain a copy at http://www.gnu.org/licenses/old-licenses/lgpl-2.1.html
 * or from the Free Software Foundation, Inc.,
 * 51 Franklin Street, Fifth Floor, Boston, MA 02110-1301 USA.
 *
 * This program is distributed in the hope that it will be useful, but WITHOUT ANY WARRANTY;
 * without even the implied warranty of MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the GNU Lesser General Public License for more details.
 *
 *
 * Copyright (c) 2002-2018 Hitachi Vantara. All rights reserved.
 *
 */

package org.pentaho.platform.web.http.api.resources;

import org.glassfish.jersey.jettison.JettisonMarshaller;
import org.glassfish.jersey.jettison.JettisonUnmarshaller;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.ContentHandler;
import org.xml.sax.InputSource;

import jakarta.ws.rs.BadRequestException;
import jakarta.ws.rs.WebApplicationException;
import jakarta.ws.rs.core.MediaType;
import jakarta.ws.rs.core.MultivaluedMap;
import jakarta.ws.rs.ext.ContextResolver;
import jakarta.ws.rs.ext.MessageBodyReader;
import jakarta.ws.rs.ext.MessageBodyWriter;
import jakarta.ws.rs.ext.Provider;
import jakarta.xml.bind.Binder;
import jakarta.xml.bind.JAXBContext;
import jakarta.xml.bind.JAXBElement;
import jakarta.xml.bind.JAXBException;
import jakarta.xml.bind.JAXBIntrospector;
import jakarta.xml.bind.MarshalException;
import jakarta.xml.bind.Marshaller;
import jakarta.xml.bind.PropertyException;
import jakarta.xml.bind.SchemaOutputResolver;
import jakarta.xml.bind.UnmarshalException;
import jakarta.xml.bind.Unmarshaller;
import jakarta.xml.bind.UnmarshallerHandler;
import jakarta.xml.bind.ValidationEventHandler;
import jakarta.xml.bind.annotation.XmlRootElement;
import jakarta.xml.bind.annotation.adapters.XmlAdapter;
import jakarta.xml.bind.attachment.AttachmentMarshaller;
import jakarta.xml.bind.attachment.AttachmentUnmarshaller;

import javax.xml.XMLConstants;
import javax.xml.namespace.NamespaceContext;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.stream.XMLEventReader;
import javax.xml.stream.XMLEventWriter;
import javax.xml.stream.XMLStreamReader;
import javax.xml.stream.XMLStreamWriter;
import javax.xml.transform.Result;
import javax.xml.transform.Source;
import javax.xml.validation.Schema;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Reader;
import java.io.Writer;
import java.lang.annotation.Annotation;
import java.lang.reflect.Field;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Supplies the JAXB context the platform REST API uses for XML and JSON.
 * <p>
 * XML goes through the plain JAXB marshaller. JSON keeps the "mapped" notation the platform API has always sent:
 * <ul>
 *   <li>the JSON object is the bean itself, with no root name around it;</li>
 *   <li>attributes are written as {@code "@name"} and element text next to attributes as {@code "$"};</li>
 *   <li>every simple value, numbers and booleans included, is a JSON string;</li>
 *   <li>repeated elements become a JSON array, and so do the element names configured as arrays, even with one
 *   element;</li>
 *   <li>an empty element is {@code null}, or {@code {}} when its name is configured as an array.</li>
 * </ul>
 * The JSON side plugs into Jersey's Jettison JSON providers through their public {@code JettisonMarshaller} and
 * {@code JettisonUnmarshaller} interfaces; the notation itself is written here.
 * <p>
 * The resolver also reads and writes JSON collections of JAXB root elements, as
 * {@code {"elementName":[...]}}, or a JSON {@code null} for an empty one, as the platform API has always done. Being one
 * class, wherever the resolver is registered the collection format comes with it.
 */
@Provider
public class JAXBContextResolver
  implements ContextResolver<JAXBContext>, MessageBodyWriter<Collection<?>>, MessageBodyReader<Collection<?>> {

  private JAXBContext context;
  @SuppressWarnings( "rawtypes" )
  private final ArrayList<Class> types = new ArrayList<Class>();
  private final ArrayList<String> arrays = new ArrayList<String>();
  private final Logger logger = LoggerFactory.getLogger( getClass() );

  public JAXBContextResolver() throws Exception {
    types.add( ArrayList.class );
    types.add( JaxbList.class );
    types.add( Setting.class );
    arrays.add( "list" );
    arrays.add( "values" );
    arrays.add( "setting" );
    context = createContext( types, arrays );
  }

  public JAXBContext getContext( Class<?> objectType ) {
    synchronized ( types ) {
      if ( types.contains( objectType ) ) {
        return context;
      }

      // need to see if class has any ArrayList types, if so, add those to arrays
      List<String> newArrays = new ArrayList<String>( arrays );
      Field[] fields = objectType.getDeclaredFields();
      for ( int i = 0; i < fields.length; i++ ) {
        if ( fields[i].getType().isAssignableFrom( ArrayList.class ) ) {
          newArrays.add( lowerFirst( fields[i].getName() ) );
        }
      }
      newArrays.add( lowerFirst( objectType.getSimpleName() ) );

      List<Class> newTypes = new ArrayList<Class>( types );
      newTypes.add( objectType );
      try {
        JAXBContext newContext = createContext( newTypes, newArrays );
        types.add( objectType );
        arrays.clear();
        arrays.addAll( newArrays );
        context = newContext;
        return context;
      } catch ( JAXBException | RuntimeException e ) {
        logger.error( "Error creating JAXBContext for class " + objectType, e );
      }
      return null;
    }
  }

  // JSON collections and arrays of JAXB root elements

  private static boolean isJson( MediaType mediaType ) {
    return mediaType != null && ( MediaType.APPLICATION_JSON_TYPE.isCompatible( mediaType )
      && !mediaType.isWildcardType() && !mediaType.isWildcardSubtype()
      || mediaType.getSubtype().endsWith( "+json" ) );
  }

  /**
   * The element type of a collection of JAXB root elements, or null when the type is something else.
   */
  static Class<?> elementClass( Class<?> type, Type genericType ) {
    Type element = null;
    if ( Collection.class.isAssignableFrom( type ) && genericType instanceof ParameterizedType ) {
      Type[] arguments = ( (ParameterizedType) genericType ).getActualTypeArguments();
      if ( arguments.length == 1 ) {
        element = arguments[ 0 ];
      }
    }
    if ( element instanceof Class && ( (Class<?>) element ).isAnnotationPresent( XmlRootElement.class ) ) {
      return (Class<?>) element;
    }
    return null;
  }

  private static boolean isSupportedCollection( Class<?> type ) {
    return type.isAssignableFrom( ArrayList.class ) || type.isAssignableFrom( LinkedHashSet.class );
  }

  @Override
  public boolean isWriteable( Class<?> type, Type genericType, Annotation[] annotations, MediaType mediaType ) {
    return isJson( mediaType ) && elementClass( type, genericType ) != null;
  }

  @Override
  public long getSize( Collection<?> o, Class<?> type, Type genericType, Annotation[] annotations, MediaType mediaType ) {
    return -1;
  }

  @Override
  public void writeTo( Collection<?> items, Class<?> type, Type genericType, Annotation[] annotations, MediaType mediaType,
                       MultivaluedMap<String, Object> httpHeaders, OutputStream entityStream ) throws IOException {
    Class<?> elementClass = elementClass( type, genericType );
    JAXBContext jaxbContext = getContext( elementClass );
    if ( !( jaxbContext instanceof MappedJsonJaxbContext ) ) {
      throw new WebApplicationException( "No JAXB context for " + elementClass );
    }
    Writer writer = new OutputStreamWriter( entityStream, charset( mediaType ) );
    try {
      ( (MappedJsonMarshaller) jaxbContext.createMarshaller() ).marshallCollectionToJSON( items, writer );
    } catch ( JAXBException e ) {
      throw new WebApplicationException( e );
    }
    writer.flush();
  }

  @Override
  public boolean isReadable( Class<?> type, Type genericType, Annotation[] annotations, MediaType mediaType ) {
    return isJson( mediaType ) && isSupportedCollection( type ) && elementClass( type, genericType ) != null;
  }

  @Override
  public Collection<?> readFrom( Class<Collection<?>> type, Type genericType, Annotation[] annotations, MediaType mediaType,
                          MultivaluedMap<String, String> httpHeaders, InputStream entityStream ) throws IOException {
    Class<?> elementClass = elementClass( type, genericType );
    JAXBContext jaxbContext = getContext( elementClass );
    if ( !( jaxbContext instanceof MappedJsonJaxbContext ) ) {
      throw new WebApplicationException( "No JAXB context for " + elementClass );
    }
    List<Object> items;
    try {
      items = ( (MappedJsonUnmarshaller) jaxbContext.createUnmarshaller() )
        .unmarshalCollectionFromJSON( new InputStreamReader( entityStream, charset( mediaType ) ), elementClass );
    } catch ( UnmarshalException e ) {
      throw new BadRequestException( e );
    } catch ( JAXBException e ) {
      throw new WebApplicationException( e );
    }
    if ( type.isAssignableFrom( ArrayList.class ) ) {
      return new ArrayList<Object>( items );
    }
    return new LinkedHashSet<Object>( items );
  }

  private static Charset charset( MediaType mediaType ) {
    String name = mediaType == null ? null : mediaType.getParameters().get( MediaType.CHARSET_PARAMETER );
    if ( name != null ) {
      try {
        return Charset.forName( name );
      } catch ( IllegalArgumentException e ) {
        // fall back to UTF-8, the JSON default
      }
    }
    return StandardCharsets.UTF_8;
  }

  private static String lowerFirst( String name ) {
    if ( name.isEmpty() ) {
      return name;
    }
    return name.substring( 0, 1 ).toLowerCase() + name.substring( 1 );
  }

  @SuppressWarnings( "rawtypes" )
  private static JAXBContext createContext( List<Class> types, List<String> arrays ) throws JAXBException {
    JAXBContext xmlContext = JAXBContext.newInstance( types.toArray( new Class[ types.size() ] ) );
    return new MappedJsonJaxbContext( xmlContext, new HashSet<String>( arrays ) );
  }

  /**
   * A JAXB context whose marshallers and unmarshallers handle XML as usual and JSON in mapped notation.
   */
  static final class MappedJsonJaxbContext extends JAXBContext {
    private final JAXBContext delegate;
    private final Set<String> arrays;

    MappedJsonJaxbContext( JAXBContext delegate, Set<String> arrays ) {
      this.delegate = delegate;
      this.arrays = Collections.unmodifiableSet( arrays );
    }

    Set<String> getArrayElements() {
      return arrays;
    }

    @Override
    public Marshaller createMarshaller() throws JAXBException {
      return new MappedJsonMarshaller( delegate.createMarshaller(), arrays );
    }

    @Override
    public Unmarshaller createUnmarshaller() throws JAXBException {
      return new MappedJsonUnmarshaller( delegate.createUnmarshaller() );
    }

    @Override
    public <T> Binder<T> createBinder( Class<T> domType ) {
      return delegate.createBinder( domType );
    }

    @Override
    public Binder<Node> createBinder() {
      return delegate.createBinder();
    }

    @Override
    public JAXBIntrospector createJAXBIntrospector() {
      return delegate.createJAXBIntrospector();
    }

    @Override
    public void generateSchema( SchemaOutputResolver outputResolver ) throws IOException {
      delegate.generateSchema( outputResolver );
    }
  }

  /**
   * Marshals XML through the JAXB marshaller it wraps, and JSON in mapped notation.
   */
  static final class MappedJsonMarshaller implements Marshaller, JettisonMarshaller {
    private final Marshaller delegate;
    private final Set<String> arrays;
    private boolean formatted;

    MappedJsonMarshaller( Marshaller delegate, Set<String> arrays ) {
      this.delegate = delegate;
      this.arrays = arrays;
    }

    @Override
    public void marshallToJSON( Object jaxbElement, OutputStream os ) throws JAXBException {
      Charset charset = StandardCharsets.UTF_8;
      Object encoding = delegate.getProperty( Marshaller.JAXB_ENCODING );
      if ( encoding instanceof String ) {
        try {
          charset = Charset.forName( (String) encoding );
        } catch ( IllegalArgumentException e ) {
          throw new MarshalException( e );
        }
      }
      Writer writer = new OutputStreamWriter( os, charset );
      marshallToJSON( jaxbElement, writer );
      try {
        writer.flush();
      } catch ( IOException e ) {
        throw new MarshalException( e );
      }
    }

    @Override
    public void marshallToJSON( Object jaxbElement, Writer writer ) throws JAXBException {
      TreeBuildingWriter tree = new TreeBuildingWriter();
      delegate.marshal( jaxbElement, tree );
      try {
        new MappedJsonWriter( arrays, writer ).writeRoot( tree.getRoot() );
        writer.flush();
      } catch ( IOException e ) {
        throw new MarshalException( e );
      }
    }

    /**
     * Writes the items as the members of an unnamed root: {@code {"elementName":[...]}}, or {@code null} when there
     * are none.
     */
    void marshallCollectionToJSON( Collection<?> items, Writer writer ) throws JAXBException, IOException {
      TreeBuildingWriter tree = new TreeBuildingWriter();
      tree.writeStartElement( "collection" );
      for ( Object item : items ) {
        if ( item != null ) {
          delegate.marshal( item, tree );
        }
      }
      tree.writeEndElement();
      XmlNode root = tree.getRoot();
      if ( root.children.isEmpty() ) {
        writer.write( "null" );
      } else {
        new MappedJsonWriter( arrays, writer ).writeRoot( root );
      }
      writer.flush();
    }

    @Override
    public void setProperty( String name, Object value ) throws PropertyException {
      if ( JettisonMarshaller.FORMATTED.equals( name ) ) {
        // the mapped notation is always written compact, as the platform API has always sent it
        formatted = Boolean.TRUE.equals( value );
        return;
      }
      delegate.setProperty( name, value );
    }

    @Override
    public Object getProperty( String name ) throws PropertyException {
      if ( JettisonMarshaller.FORMATTED.equals( name ) ) {
        return formatted;
      }
      return delegate.getProperty( name );
    }

    @Override
    public void marshal( Object jaxbElement, Result result ) throws JAXBException {
      delegate.marshal( jaxbElement, result );
    }

    @Override
    public void marshal( Object jaxbElement, OutputStream os ) throws JAXBException {
      delegate.marshal( jaxbElement, os );
    }

    @Override
    public void marshal( Object jaxbElement, File output ) throws JAXBException {
      delegate.marshal( jaxbElement, output );
    }

    @Override
    public void marshal( Object jaxbElement, Writer writer ) throws JAXBException {
      delegate.marshal( jaxbElement, writer );
    }

    @Override
    public void marshal( Object jaxbElement, ContentHandler handler ) throws JAXBException {
      delegate.marshal( jaxbElement, handler );
    }

    @Override
    public void marshal( Object jaxbElement, Node node ) throws JAXBException {
      delegate.marshal( jaxbElement, node );
    }

    @Override
    public void marshal( Object jaxbElement, XMLStreamWriter writer ) throws JAXBException {
      delegate.marshal( jaxbElement, writer );
    }

    @Override
    public void marshal( Object jaxbElement, XMLEventWriter writer ) throws JAXBException {
      delegate.marshal( jaxbElement, writer );
    }

    @Override
    public Node getNode( Object contentTree ) throws JAXBException {
      return delegate.getNode( contentTree );
    }

    @Override
    public void setEventHandler( ValidationEventHandler handler ) throws JAXBException {
      delegate.setEventHandler( handler );
    }

    @Override
    public ValidationEventHandler getEventHandler() throws JAXBException {
      return delegate.getEventHandler();
    }

    @Override
    @SuppressWarnings( "rawtypes" )
    public void setAdapter( XmlAdapter adapter ) {
      delegate.setAdapter( adapter );
    }

    @Override
    public <A extends XmlAdapter<?, ?>> void setAdapter( Class<A> type, A adapter ) {
      delegate.setAdapter( type, adapter );
    }

    @Override
    public <A extends XmlAdapter<?, ?>> A getAdapter( Class<A> type ) {
      return delegate.getAdapter( type );
    }

    @Override
    public void setAttachmentMarshaller( AttachmentMarshaller am ) {
      delegate.setAttachmentMarshaller( am );
    }

    @Override
    public AttachmentMarshaller getAttachmentMarshaller() {
      return delegate.getAttachmentMarshaller();
    }

    @Override
    public void setSchema( Schema schema ) {
      delegate.setSchema( schema );
    }

    @Override
    public Schema getSchema() {
      return delegate.getSchema();
    }

    @Override
    public void setListener( Listener listener ) {
      delegate.setListener( listener );
    }

    @Override
    public Listener getListener() {
      return delegate.getListener();
    }
  }

  /**
   * Unmarshals XML through the JAXB unmarshaller it wraps, and JSON in mapped notation.
   */
  static final class MappedJsonUnmarshaller implements Unmarshaller, JettisonUnmarshaller {
    private static final String XSI_TYPE = "type";
    private final Unmarshaller delegate;

    MappedJsonUnmarshaller( Unmarshaller delegate ) {
      this.delegate = delegate;
    }

    @Override
    public <T> T unmarshalFromJSON( InputStream inputStream, Class<T> expectedType ) throws JAXBException {
      return unmarshalJAXBElementFromJSON( inputStream, expectedType ).getValue();
    }

    @Override
    public <T> T unmarshalFromJSON( Reader reader, Class<T> expectedType ) throws JAXBException {
      return unmarshalJAXBElementFromJSON( reader, expectedType ).getValue();
    }

    @Override
    public <T> JAXBElement<T> unmarshalJAXBElementFromJSON( InputStream inputStream, Class<T> expectedType )
      throws JAXBException {
      return unmarshalJAXBElementFromJSON( new InputStreamReader( inputStream, StandardCharsets.UTF_8 ),
        expectedType );
    }

    @Override
    public <T> JAXBElement<T> unmarshalJAXBElementFromJSON( Reader reader, Class<T> expectedType )
      throws JAXBException {
      Object json;
      try {
        json = new JsonParser( reader ).parseDocument();
      } catch ( IOException e ) {
        throw new UnmarshalException( e );
      }
      Element root = toElement( json, expectedType );
      return delegate.unmarshal( root, expectedType );
    }

    /**
     * Reads {@code {"elementName":[...]}} (or a single object for one item, or {@code {}} or {@code null} for none) into
     * the list of items.
     */
    List<Object> unmarshalCollectionFromJSON( Reader reader, Class<?> elementType ) throws JAXBException {
      Object json;
      try {
        json = new JsonParser( reader ).parseDocument();
      } catch ( IOException e ) {
        throw new UnmarshalException( e );
      }
      List<Object> items = new ArrayList<Object>();
      if ( json == null ) {
        return items;
      }
      if ( !( json instanceof Map ) ) {
        throw new UnmarshalException( "Expected a JSON object holding the items" );
      }
      Element root = toElement( json, elementType );
      for ( Node child = root.getFirstChild(); child != null; child = child.getNextSibling() ) {
        if ( child instanceof Element ) {
          items.add( delegate.unmarshal( child, elementType ).getValue() );
        }
      }
      return items;
    }

    private static Element toElement( Object json, Class<?> expectedType ) throws JAXBException {
      Document document;
      try {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware( true );
        document = factory.newDocumentBuilder().newDocument();
      } catch ( ParserConfigurationException e ) {
        throw new UnmarshalException( e );
      }
      Element root = document.createElementNS( null, rootName( expectedType ) );
      root.setAttributeNS( XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns:xsi",
        XMLConstants.W3C_XML_SCHEMA_INSTANCE_NS_URI );
      root.setAttributeNS( XMLConstants.XMLNS_ATTRIBUTE_NS_URI, "xmlns:xs", XMLConstants.W3C_XML_SCHEMA_NS_URI );
      document.appendChild( root );
      if ( json instanceof List ) {
        throw new UnmarshalException( "A JSON array cannot be read as " + expectedType.getName() );
      }
      fill( root, json );
      return root;
    }

    private static String rootName( Class<?> expectedType ) {
      XmlRootElement rootElement = expectedType.getAnnotation( XmlRootElement.class );
      if ( rootElement != null && !"##default".equals( rootElement.name() ) ) {
        return rootElement.name();
      }
      return lowerFirst( expectedType.getSimpleName().isEmpty() ? "root" : expectedType.getSimpleName() );
    }

    @SuppressWarnings( "unchecked" )
    private static void fill( Element element, Object value ) throws JAXBException {
      if ( value == null ) {
        return;
      }
      if ( value instanceof Map ) {
        for ( Map.Entry<String, Object> entry : ( (Map<String, Object>) value ).entrySet() ) {
          String key = entry.getKey();
          Object child = entry.getValue();
          if ( "$".equals( key ) ) {
            if ( child != null ) {
              element.appendChild( element.getOwnerDocument().createTextNode( scalar( child ) ) );
            }
          } else if ( key.startsWith( "@" ) ) {
            if ( child != null ) {
              String name = key.substring( 1 );
              String text = scalar( child );
              element.setAttributeNS( null, name, text );
              if ( XSI_TYPE.equals( name ) ) {
                // "@type" is how xsi:type is written, so it is read back as both
                element.setAttributeNS( XMLConstants.W3C_XML_SCHEMA_INSTANCE_NS_URI, "xsi:type", text );
              }
            }
          } else if ( child instanceof List ) {
            for ( Object item : (List<Object>) child ) {
              if ( item instanceof List ) {
                throw new UnmarshalException( "Nested JSON arrays are not supported: " + key );
              }
              if ( item != null ) {
                appendChild( element, key, item );
              }
            }
          } else if ( child != null ) {
            appendChild( element, key, child );
          }
        }
      } else {
        element.appendChild( element.getOwnerDocument().createTextNode( scalar( value ) ) );
      }
    }

    private static void appendChild( Element parent, String name, Object value ) throws JAXBException {
      Element child = parent.getOwnerDocument().createElementNS( null, name );
      parent.appendChild( child );
      fill( child, value );
    }

    private static String scalar( Object value ) throws JAXBException {
      if ( value instanceof Map || value instanceof List ) {
        throw new UnmarshalException( "A JSON object or array cannot be used as a text value" );
      }
      return String.valueOf( value );
    }

    @Override
    public Object unmarshal( File f ) throws JAXBException {
      return delegate.unmarshal( f );
    }

    @Override
    public Object unmarshal( InputStream is ) throws JAXBException {
      return delegate.unmarshal( is );
    }

    @Override
    public Object unmarshal( Reader reader ) throws JAXBException {
      return delegate.unmarshal( reader );
    }

    @Override
    public Object unmarshal( URL url ) throws JAXBException {
      return delegate.unmarshal( url );
    }

    @Override
    public Object unmarshal( InputSource source ) throws JAXBException {
      return delegate.unmarshal( source );
    }

    @Override
    public Object unmarshal( Node node ) throws JAXBException {
      return delegate.unmarshal( node );
    }

    @Override
    public <T> JAXBElement<T> unmarshal( Node node, Class<T> declaredType ) throws JAXBException {
      return delegate.unmarshal( node, declaredType );
    }

    @Override
    public Object unmarshal( Source source ) throws JAXBException {
      return delegate.unmarshal( source );
    }

    @Override
    public <T> JAXBElement<T> unmarshal( Source source, Class<T> declaredType ) throws JAXBException {
      return delegate.unmarshal( source, declaredType );
    }

    @Override
    public Object unmarshal( XMLStreamReader reader ) throws JAXBException {
      return delegate.unmarshal( reader );
    }

    @Override
    public <T> JAXBElement<T> unmarshal( XMLStreamReader reader, Class<T> declaredType ) throws JAXBException {
      return delegate.unmarshal( reader, declaredType );
    }

    @Override
    public Object unmarshal( XMLEventReader reader ) throws JAXBException {
      return delegate.unmarshal( reader );
    }

    @Override
    public <T> JAXBElement<T> unmarshal( XMLEventReader reader, Class<T> declaredType ) throws JAXBException {
      return delegate.unmarshal( reader, declaredType );
    }

    @Override
    public UnmarshallerHandler getUnmarshallerHandler() {
      return delegate.getUnmarshallerHandler();
    }

    @Override
    public void setEventHandler( ValidationEventHandler handler ) throws JAXBException {
      delegate.setEventHandler( handler );
    }

    @Override
    public ValidationEventHandler getEventHandler() throws JAXBException {
      return delegate.getEventHandler();
    }

    @Override
    public void setProperty( String name, Object value ) throws PropertyException {
      delegate.setProperty( name, value );
    }

    @Override
    public Object getProperty( String name ) throws PropertyException {
      return delegate.getProperty( name );
    }

    @Override
    public void setSchema( Schema schema ) {
      delegate.setSchema( schema );
    }

    @Override
    public Schema getSchema() {
      return delegate.getSchema();
    }

    @Override
    @SuppressWarnings( "rawtypes" )
    public void setAdapter( XmlAdapter adapter ) {
      delegate.setAdapter( adapter );
    }

    @Override
    public <A extends XmlAdapter<?, ?>> void setAdapter( Class<A> type, A adapter ) {
      delegate.setAdapter( type, adapter );
    }

    @Override
    public <A extends XmlAdapter<?, ?>> A getAdapter( Class<A> type ) {
      return delegate.getAdapter( type );
    }

    @Override
    public void setAttachmentUnmarshaller( AttachmentUnmarshaller au ) {
      delegate.setAttachmentUnmarshaller( au );
    }

    @Override
    public AttachmentUnmarshaller getAttachmentUnmarshaller() {
      return delegate.getAttachmentUnmarshaller();
    }

    @Override
    public void setListener( Listener listener ) {
      delegate.setListener( listener );
    }

    @Override
    public Listener getListener() {
      return delegate.getListener();
    }
  }

  /**
   * One element as JAXB wrote it: local name, attributes by local name, child elements and text.
   */
  static final class XmlNode {
    final String name;
    final Map<String, String> attributes = new LinkedHashMap<String, String>();
    final List<XmlNode> children = new ArrayList<XmlNode>();
    StringBuilder text;

    XmlNode( String name ) {
      this.name = name;
    }

    boolean isEmpty() {
      return attributes.isEmpty() && children.isEmpty() && text == null;
    }
  }

  /**
   * Receives what JAXB marshals and keeps it as a tree of {@link XmlNode}. Namespaces are dropped, as in the mapped
   * notation.
   */
  static final class TreeBuildingWriter implements XMLStreamWriter {
    private final Deque<XmlNode> open = new ArrayDeque<XmlNode>();
    private XmlNode root;
    private NamespaceContext namespaceContext = new EmptyNamespaceContext();

    XmlNode getRoot() {
      return root;
    }

    private void start( String localName ) {
      XmlNode node = new XmlNode( localName );
      if ( open.isEmpty() ) {
        if ( root == null ) {
          root = node;
        }
      } else {
        open.peek().children.add( node );
      }
      open.push( node );
    }

    private void attribute( String localName, String value ) {
      if ( !open.isEmpty() ) {
        open.peek().attributes.put( localName, value );
      }
    }

    private void text( String value ) {
      if ( !open.isEmpty() ) {
        XmlNode node = open.peek();
        if ( node.text == null ) {
          node.text = new StringBuilder();
        }
        node.text.append( value );
      }
    }

    @Override
    public void writeStartElement( String localName ) {
      start( localName );
    }

    @Override
    public void writeStartElement( String namespaceURI, String localName ) {
      start( localName );
    }

    @Override
    public void writeStartElement( String prefix, String localName, String namespaceURI ) {
      start( localName );
    }

    @Override
    public void writeEmptyElement( String namespaceURI, String localName ) {
      start( localName );
      open.pop();
    }

    @Override
    public void writeEmptyElement( String prefix, String localName, String namespaceURI ) {
      start( localName );
      open.pop();
    }

    @Override
    public void writeEmptyElement( String localName ) {
      start( localName );
      open.pop();
    }

    @Override
    public void writeEndElement() {
      if ( !open.isEmpty() ) {
        open.pop();
      }
    }

    @Override
    public void writeEndDocument() {
    }

    @Override
    public void close() {
    }

    @Override
    public void flush() {
    }

    @Override
    public void writeAttribute( String localName, String value ) {
      attribute( localName, value );
    }

    @Override
    public void writeAttribute( String prefix, String namespaceURI, String localName, String value ) {
      attribute( localName, value );
    }

    @Override
    public void writeAttribute( String namespaceURI, String localName, String value ) {
      attribute( localName, value );
    }

    @Override
    public void writeNamespace( String prefix, String namespaceURI ) {
    }

    @Override
    public void writeDefaultNamespace( String namespaceURI ) {
    }

    @Override
    public void writeComment( String data ) {
    }

    @Override
    public void writeProcessingInstruction( String target ) {
    }

    @Override
    public void writeProcessingInstruction( String target, String data ) {
    }

    @Override
    public void writeCData( String data ) {
      text( data );
    }

    @Override
    public void writeDTD( String dtd ) {
    }

    @Override
    public void writeEntityRef( String name ) {
    }

    @Override
    public void writeStartDocument() {
    }

    @Override
    public void writeStartDocument( String version ) {
    }

    @Override
    public void writeStartDocument( String encoding, String version ) {
    }

    @Override
    public void writeCharacters( String value ) {
      text( value );
    }

    @Override
    public void writeCharacters( char[] value, int start, int len ) {
      text( new String( value, start, len ) );
    }

    @Override
    public String getPrefix( String uri ) {
      return namespaceContext.getPrefix( uri );
    }

    @Override
    public void setPrefix( String prefix, String uri ) {
    }

    @Override
    public void setDefaultNamespace( String uri ) {
    }

    @Override
    public void setNamespaceContext( NamespaceContext context ) {
      if ( context != null ) {
        namespaceContext = context;
      }
    }

    @Override
    public NamespaceContext getNamespaceContext() {
      return namespaceContext;
    }

    @Override
    public Object getProperty( String name ) {
      throw new IllegalArgumentException( name );
    }
  }

  static final class EmptyNamespaceContext implements NamespaceContext {
    @Override
    public String getNamespaceURI( String prefix ) {
      return XMLConstants.NULL_NS_URI;
    }

    @Override
    public String getPrefix( String namespaceURI ) {
      return null;
    }

    @Override
    public Iterator<String> getPrefixes( String namespaceURI ) {
      return Collections.emptyIterator();
    }
  }

  /**
   * Writes an {@link XmlNode} tree as mapped-notation JSON.
   */
  static final class MappedJsonWriter {
    private final Set<String> arrays;
    private final Writer out;

    MappedJsonWriter( Set<String> arrays, Writer out ) {
      this.arrays = arrays;
      this.out = out;
    }

    void writeRoot( XmlNode root ) throws IOException {
      if ( root == null || root.isEmpty() ) {
        out.write( "{}" );
      } else if ( root.attributes.isEmpty() && root.children.isEmpty() ) {
        writeString( root.text.toString() );
      } else {
        writeObject( root );
      }
    }

    private void writeValue( XmlNode node ) throws IOException {
      if ( node.isEmpty() ) {
        out.write( arrays.contains( node.name ) ? "{}" : "null" );
      } else if ( node.attributes.isEmpty() && node.children.isEmpty() ) {
        writeString( node.text.toString() );
      } else {
        writeObject( node );
      }
    }

    private void writeObject( XmlNode node ) throws IOException {
      out.write( '{' );
      boolean first = true;
      for ( Map.Entry<String, String> attribute : node.attributes.entrySet() ) {
        first = writeKey( "@" + attribute.getKey(), first );
        writeString( attribute.getValue() );
      }
      if ( node.text != null && ( node.children.isEmpty() || node.text.toString().trim().length() > 0 ) ) {
        first = writeKey( "$", first );
        writeString( node.text.toString() );
      }
      Map<String, List<XmlNode>> groups = new LinkedHashMap<String, List<XmlNode>>();
      for ( XmlNode child : node.children ) {
        List<XmlNode> group = groups.get( child.name );
        if ( group == null ) {
          group = new ArrayList<XmlNode>();
          groups.put( child.name, group );
        }
        group.add( child );
      }
      for ( Map.Entry<String, List<XmlNode>> group : groups.entrySet() ) {
        first = writeKey( group.getKey(), first );
        List<XmlNode> nodes = group.getValue();
        if ( nodes.size() > 1 || arrays.contains( group.getKey() ) ) {
          out.write( '[' );
          for ( int i = 0; i < nodes.size(); i++ ) {
            if ( i > 0 ) {
              out.write( ',' );
            }
            writeValue( nodes.get( i ) );
          }
          out.write( ']' );
        } else {
          writeValue( nodes.get( 0 ) );
        }
      }
      out.write( '}' );
    }

    private boolean writeKey( String key, boolean first ) throws IOException {
      if ( !first ) {
        out.write( ',' );
      }
      writeString( key );
      out.write( ':' );
      return false;
    }

    private void writeString( String value ) throws IOException {
      out.write( '"' );
      for ( int i = 0; i < value.length(); i++ ) {
        char c = value.charAt( i );
        switch ( c ) {
          case '"':
            out.write( "\\\"" );
            break;
          case '\\':
            out.write( "\\\\" );
            break;
          case '\n':
            out.write( "\\n" );
            break;
          case '\r':
            out.write( "\\r" );
            break;
          case '\t':
            out.write( "\\t" );
            break;
          case '\b':
            out.write( "\\b" );
            break;
          case '\f':
            out.write( "\\f" );
            break;
          default:
            if ( c < 0x20 ) {
              out.write( String.format( "\\u%04x", (int) c ) );
            } else {
              out.write( c );
            }
        }
      }
      out.write( '"' );
    }
  }

  /**
   * A small JSON reader. Objects become ordered maps, arrays lists, numbers keep their literal text, and
   * {@code true}, {@code false} and {@code null} become their Java values.
   */
  static final class JsonParser {
    private final Reader in;
    private int next = -2;

    JsonParser( Reader in ) {
      this.in = in;
    }

    Object parseDocument() throws IOException {
      skipWhitespace();
      if ( peek() == 0xFEFF ) {
        read();
        skipWhitespace();
      }
      if ( peek() == -1 ) {
        throw new IOException( "Empty JSON document" );
      }
      Object value = parseValue();
      skipWhitespace();
      if ( peek() != -1 ) {
        throw new IOException( "Unexpected content after the JSON value" );
      }
      return value;
    }

    private int peek() throws IOException {
      if ( next == -2 ) {
        next = in.read();
      }
      return next;
    }

    private int read() throws IOException {
      int c = peek();
      next = -2;
      return c;
    }

    private void skipWhitespace() throws IOException {
      while ( true ) {
        int c = peek();
        if ( c == ' ' || c == '\t' || c == '\n' || c == '\r' ) {
          read();
        } else {
          return;
        }
      }
    }

    private void expect( char expected ) throws IOException {
      int c = read();
      if ( c != expected ) {
        throw new IOException( "Expected '" + expected + "' in JSON" );
      }
    }

    private Object parseValue() throws IOException {
      skipWhitespace();
      int c = peek();
      switch ( c ) {
        case '{':
          return parseObject();
        case '[':
          return parseArray();
        case '"':
          return parseString();
        case 't':
          parseWord( "true" );
          return Boolean.TRUE;
        case 'f':
          parseWord( "false" );
          return Boolean.FALSE;
        case 'n':
          parseWord( "null" );
          return null;
        default:
          if ( c == '-' || ( c >= '0' && c <= '9' ) ) {
            return parseNumber();
          }
          throw new IOException( "Unexpected character in JSON" );
      }
    }

    private Map<String, Object> parseObject() throws IOException {
      expect( '{' );
      Map<String, Object> map = new LinkedHashMap<String, Object>();
      skipWhitespace();
      if ( peek() == '}' ) {
        read();
        return map;
      }
      while ( true ) {
        skipWhitespace();
        if ( peek() != '"' ) {
          throw new IOException( "Expected a JSON object key" );
        }
        String key = parseString();
        skipWhitespace();
        expect( ':' );
        map.put( key, parseValue() );
        skipWhitespace();
        int c = read();
        if ( c == '}' ) {
          return map;
        }
        if ( c != ',' ) {
          throw new IOException( "Expected ',' or '}' in JSON object" );
        }
      }
    }

    private List<Object> parseArray() throws IOException {
      expect( '[' );
      List<Object> list = new ArrayList<Object>();
      skipWhitespace();
      if ( peek() == ']' ) {
        read();
        return list;
      }
      while ( true ) {
        list.add( parseValue() );
        skipWhitespace();
        int c = read();
        if ( c == ']' ) {
          return list;
        }
        if ( c != ',' ) {
          throw new IOException( "Expected ',' or ']' in JSON array" );
        }
      }
    }

    private String parseString() throws IOException {
      expect( '"' );
      StringBuilder sb = new StringBuilder();
      while ( true ) {
        int c = read();
        if ( c == -1 ) {
          throw new IOException( "Unterminated JSON string" );
        }
        if ( c == '"' ) {
          return sb.toString();
        }
        if ( c == '\\' ) {
          int e = read();
          switch ( e ) {
            case '"':
            case '\\':
            case '/':
              sb.append( (char) e );
              break;
            case 'b':
              sb.append( '\b' );
              break;
            case 'f':
              sb.append( '\f' );
              break;
            case 'n':
              sb.append( '\n' );
              break;
            case 'r':
              sb.append( '\r' );
              break;
            case 't':
              sb.append( '\t' );
              break;
            case 'u':
              int code = 0;
              for ( int i = 0; i < 4; i++ ) {
                int digit = Character.digit( read(), 16 );
                if ( digit < 0 ) {
                  throw new IOException( "Bad \\u escape in JSON string" );
                }
                code = code * 16 + digit;
              }
              sb.append( (char) code );
              break;
            default:
              throw new IOException( "Bad escape in JSON string" );
          }
        } else {
          sb.append( (char) c );
        }
      }
    }

    private String parseNumber() throws IOException {
      StringBuilder sb = new StringBuilder();
      while ( true ) {
        int c = peek();
        if ( c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E' || ( c >= '0' && c <= '9' ) ) {
          sb.append( (char) read() );
        } else {
          return sb.toString();
        }
      }
    }

    private void parseWord( String word ) throws IOException {
      for ( int i = 0; i < word.length(); i++ ) {
        if ( read() != word.charAt( i ) ) {
          throw new IOException( "Unexpected word in JSON" );
        }
      }
    }
  }
}
