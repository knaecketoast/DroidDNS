// Tests for the patched AdGuard Home tree. The Go overlay adds tests only.
// The real TLS listener runs on an ephemeral IPv4 loopback port. A wrapper
// models the TCP peer, preserving the production ACL, URL, SAN and HTTP stack.
import { mkdtempSync, writeFileSync, unlinkSync, rmdirSync, existsSync } from 'node:fs';
import { join, resolve, delimiter } from 'node:path';
import { spawnSync } from 'node:child_process';
import assert from 'node:assert/strict';

const repo = resolve(import.meta.dirname, '..');
const tools = join(repo, '.tools');
const source = resolve(process.argv[2] ?? join(repo, 'vendor', 'AdGuardHome'));
const goRoot = join(tools, 'go');
const go = join(goRoot, 'bin', process.platform === 'win32' ? 'go.exe' : 'go');
const target = join(source, 'internal', 'home', 'droiddns_lan_overlay_test.go');
assert(!existsSync(target), 'Unexpected real test path');
assert(existsSync(join(source, 'internal', 'home', 'droiddns_lan.go')), 'Apply the LAN patch first');
assert(existsSync(join(source, 'build', 'static', 'login.html')), 'Build the original AGH UI before testing');

const suite = String.raw`package home

import (
 "bytes"
 "context"
 "crypto/rand"
 "crypto/tls"
 "crypto/x509"
 "encoding/base64"
 "encoding/json"
 "io"
 "net"
 "net/http"
 "net/http/httptest"
 "net/netip"
 "os"
 "path/filepath"
 "runtime"
 "strings"
 "testing"
 "time"

 "github.com/AdguardTeam/AdGuardHome/internal/aghhttp"
 "github.com/AdguardTeam/AdGuardHome/internal/aghtls"
 "github.com/stretchr/testify/require"
 "golang.org/x/crypto/bcrypt"
)

func configureLAN(t *testing.T, flag, addr, cidr string) (*droidDNSLAN,error) {
 t.Helper()
 t.Setenv("DROIDDNS_LAN_ADMIN",flag)
 t.Setenv("DROIDDNS_LISTEN",addr)
 t.Setenv("DROIDDNS_SUBNET",cidr)
 return droidDNSLANFromEnv()
}

func TestDroidDNSLANSelection(t *testing.T) {
 for _, flag := range []string{"","0"} {
  lan,err:=configureLAN(t,flag,"192.168.10.2:53","192.168.10.0/24")
  require.NoError(t,err)
  require.Nil(t,lan)
  require.NoError(t,new(webAPI).startDroidDNSLAN(t.Context()))
 }
 for _, values := range [][3]string{
  {"true","192.168.10.2:53","192.168.10.0/24"},
  {"1","",""},{"1","127.0.0.1:8053","127.0.0.1/32"},{"1","[::1]:8053","::1/128"},
  {"1","10.20.30.40:8443","10.0.0.0/8"},{"1","192.168.10.2:53","192.168.10.0/0"},
  {"1","192.168.10.2:53","192.168.11.0/24"},{"1","0.0.0.0:53","0.0.0.0/0"},
  {"1","192.168.10.2:53",""},{"1","203.0.113.1:53","203.0.113.0/24"},
  {"1","[2001:db8::1]:53","2001:db8::/64"},{"1","[fd12::2%wlan0]:53","fd12::/64"},
  {"1","[::ffff:10.20.30.40]:53","::ffff:10.20.30.0/120"},
 } {
  lan,err:=configureLAN(t,values[0],values[1],values[2])
  require.Error(t,err)
  require.Nil(t,lan)
 }
 lan,err:=configureLAN(t,"1","[fd12::2]:53","fd12::/64")
 require.NoError(t,err)
 require.Equal(t,"[fd12::2]:8443",lan.bind.String())
 require.Equal(t,netip.MustParsePrefix("fd12::/64"),lan.clients)
 for _, a:= range []*auth{nil,{isUserless:true},{isGLiNet:true}} {
   web:=&webAPI{conf:&webAPIConfig{},auth:a}
   require.Error(t,web.startDroidDNSLAN(t.Context()))
 }
}

func TestDroidDNSLANIdentity(t *testing.T) {
 dir:=t.TempDir()
 lan,err:=configureLAN(t,"1","192.168.10.2:8053","192.168.10.2/24")
 require.NoError(t,err)
 require.Equal(t,"192.168.10.2:8443",lan.bind.String())
 require.Equal(t,"192.168.10.0/24",lan.clients.String())
 cert,err:=lan.certificate(dir)
 require.NoError(t,err)
 keyPath:=filepath.Join(dir,"lan-admin.key")
 stat,err:=os.Stat(keyPath)
 require.NoError(t,err)
 if runtime.GOOS!="windows"{require.Equal(t,os.FileMode(0600),stat.Mode().Perm())}
 again,err:=lan.certificate(dir)
 require.NoError(t,err)
 require.True(t,bytes.Equal(cert.Certificate[0],again.Certificate[0]))
 leaf,err:=x509.ParseCertificate(cert.Certificate[0])
 require.NoError(t,err)
 require.NoError(t,leaf.VerifyHostname("192.168.10.2"))
 require.Error(t,leaf.VerifyHostname("192.168.10.3"))
 require.Error(t,leaf.VerifyHostname("localhost"))
 require.NoError(t,leaf.CheckSignature(leaf.SignatureAlgorithm,leaf.RawTBSCertificate,leaf.Signature))
 require.False(t,leaf.IsCA)
 lan,err=configureLAN(t,"1","[fd12::2]:53","fd12::/64")
 require.NoError(t,err)
 rotated,err:=lan.certificate(dir)
 require.NoError(t,err)
 require.False(t,bytes.Equal(cert.Certificate[0],rotated.Certificate[0]))
 leaf,err=x509.ParseCertificate(rotated.Certificate[0])
 require.NoError(t,err)
 require.NoError(t,leaf.VerifyHostname("fd12::2"))
 require.Error(t,leaf.VerifyHostname("192.168.10.2"))
 require.NoError(t,os.WriteFile(keyPath,[]byte("malformed"),0600))
 _,err=lan.certificate(dir)
 require.Error(t,err)
 require.NoError(t,os.Remove(keyPath))
 _,err=lan.certificate(dir)
 require.Error(t,err)
}

type testLANConn struct { net.Conn; remote *net.TCPAddr }
func (c testLANConn) RemoteAddr() net.Addr { return c.remote }
type testLANListener struct { net.Listener; peer string }
func (l testLANListener) Accept() (net.Conn,error) {
 c,err:=l.Listener.Accept()
 if err!=nil{return nil,err}
 return testLANConn{c,&net.TCPAddr{IP:net.ParseIP(l.peer),Port:12345}},nil
}

func TestDroidDNSLANPeer(t *testing.T) {
 lan,err:=configureLAN(t,"1","192.168.10.2:53","192.168.10.0/24")
 require.NoError(t,err)
 protected:=lan.protect(http.HandlerFunc(func(w http.ResponseWriter,r *http.Request){
  require.Empty(t,r.Header.Get("X-Forwarded-For"))
  w.WriteHeader(http.StatusNoContent)
 }))
 for _,tc:=range []struct{peer string;want int}{
   {"192.168.10.33:1",204},{"192.168.11.33:1",403},{"127.0.0.1:1",403},{"malformed",403},
 }{
  r:=httptest.NewRequest("GET","/",nil)
  r.TLS=&tls.ConnectionState{}
  r.Host=lan.bind.String()
  r.RemoteAddr=tc.peer
  r.Header.Set("X-Forwarded-For","192.168.10.77")
  recorder:=httptest.NewRecorder()
  protected.ServeHTTP(recorder,r)
  require.Equal(t,tc.want,recorder.Code)
 }
 // A real loopback TCP peer is rejected by the production pre-TLS listener.
 raw,err:=net.Listen("tcp4","127.0.0.1:0")
 require.NoError(t,err)
 defer raw.Close()
 gated:=&droidDNSListener{Listener:raw,clients:lan.clients}
 ended:=make(chan error,1)
 go func(){c,e:=gated.Accept();if c!=nil {c.Close()};ended<-e}()
 c,err:=net.DialTimeout("tcp4",raw.Addr().String(),time.Second)
 require.NoError(t,err)
 defer c.Close()
 require.NoError(t,c.SetReadDeadline(time.Now().Add(2*time.Second)))
 _,err=c.Read(make([]byte,1))
 require.Error(t,err)
 require.False(t,os.IsTimeout(err))
 raw.Close()
 require.Error(t,<-ended)
}

func TestDroidDNSLANWeb(t *testing.T) {
 storeGlobals(t)
 temp:=t.TempDir()
 ctx:=t.Context()
 const username="Home.DNS_42"
 password:="Große Wörter: " + base64.RawURLEncoding.EncodeToString(randomLANBytes(t))
 passwordHash,err:=bcrypt.GenerateFromPassword([]byte(password),bcrypt.MinCost)
 require.NoError(t,err)
 credentials,err:=newAuth(ctx,&authConfig{
  baseLogger:testLogger,rateLimiter:emptyRateLimiter{},trustedProxies:testTrustedProxies,
  dbFilename:filepath.Join(temp,"sessions.db"),sessionTTL:time.Hour,
  users:[]webUser{{Name:username,PasswordHash:string(passwordHash)}},
 })
 require.NoError(t,err)
 defer credentials.close(context.Background())
 manager,err:=aghtls.NewDefaultManager(ctx,&aghtls.DefaultManagerConfig{Logger:testLogger})
 require.NoError(t,err)
 webMW:=&webMw{}
 mux:=http.NewServeMux()
 web:=newTestWeb(t,&webConfig{
  clientBuildFS:os.DirFS("../.."),workDir:temp,auth:credentials,tlsManager:manager,mux:mux,
  httpReg:aghhttp.NewDefaultRegistrar(mux,webMW.wrap),
 })
 webMW.set(web)
 t.Setenv("DROIDDNS_PROOF_KEY","local-test-key")
 lan,err:=configureLAN(t,"1","192.168.10.2:53","192.168.10.0/24")
 require.NoError(t,err)
 server,err:=lan.server(temp,web.authenticatedMux(web.logger))
 require.NoError(t,err)
 web.lanAdmin.Store(server)
 require.Equal(t,"192.168.10.2:8443",server.Addr)
 require.Equal(t,uint16(tls.VersionTLS12),server.TLSConfig.MinVersion)
 raw,err:=net.Listen("tcp4","127.0.0.1:0")
 require.NoError(t,err)
 gated:=&droidDNSListener{
  Listener:testLANListener{raw,"192.168.10.17"},clients:lan.clients,
 }
 stopped:=make(chan error,1)
 go func(){stopped<-server.ServeTLS(gated,"","")}()
 defer func(){server.Close();require.ErrorIs(t,<-stopped,http.ErrServerClosed)}()
 certPEM,err:=os.ReadFile(filepath.Join(temp,"lan-admin.crt"))
 require.NoError(t,err)
 pool:=x509.NewCertPool()
 require.True(t,pool.AppendCertsFromPEM(certPEM))
 dialer:=net.Dialer{Timeout:2*time.Second}
 tlsConfig:=&tls.Config{RootCAs:pool,MinVersion:tls.VersionTLS12,MaxVersion:tls.VersionTLS12}
 tr:=&http.Transport{TLSClientConfig:tlsConfig,DialContext:func(ctx context.Context,network,addr string)(net.Conn,error){
  return dialer.DialContext(ctx,"tcp4",raw.Addr().String())
 }}
 defer tr.CloseIdleConnections()
 client:=&http.Client{Transport:tr,Timeout:5*time.Second,CheckRedirect:func(*http.Request,[]*http.Request)error{return http.ErrUseLastResponse}}
 origin:="https://"+server.Addr
 request:=func(method,path,body string,want int,edit func(*http.Request)) (*http.Response,string){
  t.Helper()
  req,e:=http.NewRequestWithContext(ctx,method,origin+path,strings.NewReader(body))
  require.NoError(t,e)
  req.Header.Set("Content-Type","application/json")
  if edit!=nil{edit(req)}
  response,e:=client.Do(req)
  require.NoError(t,e)
  defer response.Body.Close()
  payload,e:=io.ReadAll(io.LimitReader(response.Body,1<<20))
  require.NoError(t,e)
  require.Equal(t,want,response.StatusCode,path)
  require.Equal(t,"HTTP/1.1",response.Proto)
  require.Empty(t,response.Header.Get("X-DroidDNS-Proof"))
  require.Empty(t,response.Header.Get("Access-Control-Allow-Origin"))
  require.Equal(t,"DENY",response.Header.Get("X-Frame-Options"))
  return response,string(payload)
 }
 request("GET","/control/status","",401,nil)
 request("GET","/","",302,nil)
 _,page:=request("GET","/login.html","",200,nil)
 require.Contains(t,page,"login.")
 request("GET","/control/status","",403,func(r *http.Request){r.Host="attacker.invalid:8443"})
 request("GET","/control/status","",403,func(r *http.Request){r.Header.Set("Sec-Fetch-Site","cross-site")})
 request("GET","/control/status","",403,func(r *http.Request){r.Header.Set("Origin","null")})
 request("GET","/control/status","",403,func(r *http.Request){r.Header["Origin"]=[]string{origin,origin}})
 request("HEAD","/droiddns-proof","",404,func(r *http.Request){r.Header.Set("X-DroidDNS-Nonce",strings.Repeat("a",32))})
 for _,path:=range []string{"/dns-query","/control/install/get_addresses","/apple/doh.mobileconfig","/install.html"}{
  request("GET",path,"",404,nil)
 }
 login,_:=json.Marshal(loginJSON{Name:username,Password:password})
 request("POST","/control/login",string(login),403,nil)
 request("POST","/control/login",string(login),403,func(r *http.Request){r.Header.Set("Origin","https://attacker.invalid")})
 same:=func(r *http.Request){r.Header.Set("Origin",origin);r.Header.Set("Sec-Fetch-Site","same-origin")}
 request("POST","/control/login","{}",403,same)
 oldLogin,_:=json.Marshal(loginJSON{Name:"admin",Password:password})
 request("POST","/control/login",string(oldLogin),403,same)
 response,_:=request("POST","/control/login",string(login),200,same)
 cookies:=response.Cookies()
 require.Len(t,cookies,1)
 cookie:=cookies[0]
 require.True(t,cookie.Secure && cookie.HttpOnly && cookie.SameSite==http.SameSiteStrictMode)
 signedIn:=func(r *http.Request){r.AddCookie(cookie)}
 _,index:=request("GET","/","",200,signedIn)
 require.Contains(t,index,"main.")
 _,status:=request("GET","/control/status","",200,signedIn)
 require.Contains(t,status,"dhcp_available")
 request("GET","/control/profile","",200,signedIn)
 request("GET","/control/logout","",302,signedIn)
 request("GET","/control/status","",401,signedIn)
 request("GET","/control/status","",200,func(r *http.Request){r.SetBasicAuth(username,password)})
}

func randomLANBytes(t *testing.T) []byte {
 buf:=make([]byte,24)
 _,err:=rand.Read(buf)
 require.NoError(t,err)
 return buf
}
`;

const work = mkdtempSync(join(tools, 'lan-test-'));
const overlay = join(work, 'overlay.json');
const fixture = join(work, 'lan_test.go');
try {
    writeFileSync(fixture, suite);
    writeFileSync(overlay, JSON.stringify({ Replace: { [target]: fixture } }));
    const result = spawnSync(go, [
        'test', '-overlay=' + overlay, '-mod=readonly', '-count=1', '-timeout=45s',
        '-run', '^TestDroidDNSLAN', '-v', './internal/home',
    ], {
        cwd: source, windowsHide: true, timeout: 120000, stdio: 'inherit',
        env: {
            ...process.env, GOROOT: goRoot, GOPATH: join(tools, 'gopath'), GOCACHE: join(tools, 'gocache'),
            GOENV: 'off', GOWORK: 'off', GOTOOLCHAIN: 'local', GOPROXY: 'off', GOSUMDB: 'off',
            GOFLAGS: '', GOARCH: process.arch === 'x64' ? 'amd64' : process.arch,
            GOOS: process.platform === 'win32' ? 'windows' : process.platform,
            CGO_ENABLED: '0', PATH: join(goRoot, 'bin') + delimiter + process.env.PATH,
        },
    });
    if (result.error) throw result.error;
    assert.equal(result.status, 0, 'LAN host tests failed');
} finally {
    for (const file of [overlay, fixture]) if (existsSync(file)) unlinkSync(file);
    rmdirSync(work);
}
